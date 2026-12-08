import { readFile, unlink } from 'node:fs/promises';
import path from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';

const SESSION_MARKER = 'WTR_IDE_BROWSER_SESSION:';
const SESSION_STOP_MARKER = 'WTR_IDE_BROWSER_SESSION_STOP:';
const RUN_STOP_MARKER = 'WTR_IDE_BROWSER_STOP:';

export default function createIdeBrowserLauncher({
  token,
  readyDirectory,
  startupTimeoutMs = 60_000,
  writeSessionMarker = (marker) => process.stdout.write(marker),
}) {
  if (
    typeof token !== 'string' ||
    token.length === 0 ||
    typeof readyDirectory !== 'string' ||
    readyDirectory.length === 0 ||
    typeof writeSessionMarker !== 'function'
  ) {
    throw new Error('The IDE browser launcher requires a run token and a readiness directory.');
  }

  const sessions = new Map();
  let stopped = false;

  function localUrl(url) {
    let parsed;
    try {
      parsed = new URL(url);
    } catch {
      throw new Error('WTR supplied an invalid session URL to the IDE browser launcher.');
    }
    const host = parsed.hostname.replace(/^\[|\]$/g, '').toLowerCase();
    if (!['http:', 'https:'].includes(parsed.protocol) || !['localhost', '127.0.0.1', '::1'].includes(host) || parsed.username || parsed.password) {
      throw new Error('The IDE browser launcher only accepts loopback WTR session URLs.');
    }
    return parsed.href;
  }

  function sessionKey(sessionId) {
    if (typeof sessionId !== 'string' || sessionId.length === 0 || Buffer.byteLength(sessionId, 'utf8') > 128) {
      throw new Error('WTR supplied an invalid session identifier to the IDE browser launcher.');
    }
    return Buffer.from(sessionId, 'utf8').toString('base64url');
  }

  async function waitForDebugger(sessionId, key) {
    const deadline = Date.now() + startupTimeoutMs;
    const acknowledgementFile = path.join(readyDirectory, `${key}.ready`);
    const readyPrefix = `ready:${token}:${key}`;
    const errorPrefix = `error:${token}:${key}:`;
    while (!stopped && Date.now() < deadline) {
      try {
        const response = (await readFile(acknowledgementFile, 'utf8')).trim();
        if (response === readyPrefix) return;
        if (response.startsWith(errorPrefix)) throw new Error(response.slice(errorPrefix.length));
      } catch (error) {
        if (error.code !== 'ENOENT') throw error;
      }
      await delay(25);
    }
    if (stopped) throw new Error('The IDE browser launcher stopped before the debugger started.');
    throw new Error(`The IDE JavaScript debugger did not start within ${startupTimeoutMs}ms for WTR session ${sessionId}.`);
  }

  function signalSessionStopped(sessionId) {
    writeSessionMarker(`${SESSION_STOP_MARKER}${token}:${sessionKey(sessionId)}\n`);
  }

  return {
    name: 'IDE JavaScript Debug',
    type: 'wtr-ide-javascript-debug',
    concurrency: 1,

    async initialize(_config, testFiles) {
      if (!Array.isArray(testFiles) || testFiles.length === 0) {
        throw new Error('The experimental IDE browser launcher requires at least one resolved test file.');
      }
    },

    async startSession(sessionId, url) {
      if (stopped) throw new Error('The IDE browser launcher has already stopped.');
      const sessionUrl = localUrl(url);
      const key = sessionKey(sessionId);
      if (sessions.has(sessionId)) throw new Error(`WTR browser session ${sessionId} is already active.`);
      const acknowledgementFile = path.join(readyDirectory, `${key}.ready`);
      await unlink(acknowledgementFile).catch((error) => {
        if (error.code !== 'ENOENT') throw error;
      });
      if (stopped) throw new Error('The IDE browser launcher stopped before the debugger started.');
      sessions.set(sessionId, { url: sessionUrl, active: false });
      const encodedUrl = Buffer.from(sessionUrl).toString('base64url');
      writeSessionMarker(`${SESSION_MARKER}${token}:${key}:${encodedUrl}\n`);
      await waitForDebugger(sessionId, key);
      const session = sessions.get(sessionId);
      if (!session || stopped) throw new Error('The WTR session stopped before its IDE browser became active.');
      session.active = true;
    },

    isActive(sessionId) {
      return !stopped && sessions.get(sessionId)?.active === true;
    },

    getBrowserUrl(sessionId) {
      return sessions.get(sessionId)?.url;
    },

    async stopSession(sessionId) {
      if (sessions.delete(sessionId)) signalSessionStopped(sessionId);
      return {};
    },

    async startDebugSession(sessionId, url) {
      return this.startSession(sessionId, url);
    },

    async stop() {
      if (stopped) return;
      stopped = true;
      for (const sessionId of sessions.keys()) signalSessionStopped(sessionId);
      sessions.clear();
      writeSessionMarker(`${RUN_STOP_MARKER}${token}\n`);
    },
  };
}