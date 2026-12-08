const assert = require('node:assert/strict');
const { mkdir, mkdtemp, rm, writeFile } = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const test = require('node:test');

const launcherModule = path.resolve(__dirname, '../src/main/resources/ide-browser-launcher.mjs');
const MARKER = 'WTR_IDE_BROWSER_SESSION:';
const STOP_MARKER = 'WTR_IDE_BROWSER_SESSION_STOP:';
const RUN_STOP_MARKER = 'WTR_IDE_BROWSER_STOP:';

async function createLauncher(readyDirectory, options = {}) {
  const { default: createIdeBrowserLauncher } = await import(pathToFileURL(launcherModule));
  return createIdeBrowserLauncher({
    token: 'test-token',
    readyDirectory,
    startupTimeoutMs: 200,
    writeSessionMarker: () => {},
    ...options,
  });
}

function acknowledgementPath(directory, sessionId) {
  return path.join(directory, `${Buffer.from(sessionId).toString('base64url')}.ready`);
}

test('starts one local WTR session after IDE debugger startup is acknowledged', { concurrency: false }, async () => {
  const directory = await mkdtemp(path.join(os.tmpdir(), 'wtr-ide-launcher-'));
  const readyDirectory = path.join(directory, 'ready');
  await mkdir(readyDirectory);
  let output = '';
  let markStarted;
  const markerStarted = new Promise((resolve) => { markStarted = resolve; });
  const launcher = await createLauncher(readyDirectory, {
    writeSessionMarker: (marker) => {
      output += marker;
      markStarted();
    },
  });

  try {
    await launcher.initialize({}, ['/repo/test/one.test.js']);
    const session = launcher.startSession('session-1', 'http://localhost:8000/test/one.test.js?wtr-session=abc');
    await markerStarted;
    assert.match(output, new RegExp(`^${MARKER}test-token:`));
    await writeFile(acknowledgementPath(readyDirectory, 'session-1'), 'ready:test-token:c2Vzc2lvbi0x');
    await session;

    const [marker, runToken, encodedSession, encodedUrl] = output.trim().split(':');
    assert.equal(marker, 'WTR_IDE_BROWSER_SESSION');
    assert.equal(runToken, 'test-token');
    assert.equal(Buffer.from(encodedSession, 'base64url').toString(), 'session-1');
    assert.equal(Buffer.from(encodedUrl, 'base64url').toString(), 'http://localhost:8000/test/one.test.js?wtr-session=abc');
    assert.equal(launcher.isActive('session-1'), true);
    assert.equal(await launcher.getBrowserUrl('session-1'), 'http://localhost:8000/test/one.test.js?wtr-session=abc');
    assert.deepEqual(await launcher.stopSession('session-1'), {});
    assert.equal(launcher.isActive('session-1'), false);
  } finally {
    await launcher.stop();
    await rm(directory, { recursive: true, force: true });
  }
});

test('accepts multiple resolved test files and starts their sessions sequentially', { concurrency: false }, async () => {
  const directory = await mkdtemp(path.join(os.tmpdir(), 'wtr-ide-launcher-'));
  const readyDirectory = path.join(directory, 'ready');
  await mkdir(readyDirectory);
  const output = [];
  const markersStarted = [];
  const markerPromises = [0, 1].map(() => new Promise((resolve) => markersStarted.push(resolve)));
  let startedCount = 0;
  const launcher = await createLauncher(readyDirectory, {
    writeSessionMarker: (marker) => {
      output.push(marker.trim());
      if (marker.startsWith(MARKER)) markersStarted[startedCount++]();
    },
  });

  try {
    await launcher.initialize({}, ['/repo/one.test.js', '/repo/two.test.js']);
    const first = launcher.startSession('session-1', 'http://localhost:8000/test/one.test.js?wtr-session=one');
    await markerPromises[0];
    await writeFile(acknowledgementPath(readyDirectory, 'session-1'), 'ready:test-token:c2Vzc2lvbi0x');
    await first;

    await writeFile(acknowledgementPath(readyDirectory, 'session-2'), 'ready:test-token:c2Vzc2lvbi0y');
    const second = launcher.startSession('session-2', 'http://localhost:8000/test/two.test.js?wtr-session=two');
    await markerPromises[1];
    await new Promise((resolve) => setTimeout(resolve, 30));
    assert.equal(launcher.isActive('session-2'), false, 'a stale session acknowledgement must not release the new browser');
    await writeFile(acknowledgementPath(readyDirectory, 'session-2'), 'ready:test-token:c2Vzc2lvbi0y');
    await second;

    assert.equal(launcher.isActive('session-1'), true);
    assert.equal(launcher.isActive('session-2'), true);
    assert.equal(output.length, 2);
    assert.deepEqual(
      output.map((line) => Buffer.from(line.split(':')[2], 'base64url').toString()),
      ['session-1', 'session-2'],
    );
    await launcher.stopSession('session-1');
    assert.equal(launcher.isActive('session-1'), false);
    assert.equal(launcher.isActive('session-2'), true);
    await launcher.stop();
    assert.deepEqual(output.filter((line) => line.startsWith(STOP_MARKER)), [
      `${STOP_MARKER}test-token:c2Vzc2lvbi0x`,
      `${STOP_MARKER}test-token:c2Vzc2lvbi0y`,
    ]);
    assert.deepEqual(output.filter((line) => line.startsWith(RUN_STOP_MARKER)), [
      `${RUN_STOP_MARKER}test-token`,
    ]);
  } finally {
    await launcher.stop();
    await rm(directory, { recursive: true, force: true });
  }
});

test('signals a known session stop once and ignores unknown or duplicate stops', { concurrency: false }, async () => {
  const directory = await mkdtemp(path.join(os.tmpdir(), 'wtr-ide-launcher-'));
  const readyDirectory = path.join(directory, 'ready');
  await mkdir(readyDirectory);
  const output = [];
  let markStarted;
  const markerStarted = new Promise((resolve) => { markStarted = resolve; });
  const launcher = await createLauncher(readyDirectory, {
    writeSessionMarker: (marker) => {
      output.push(marker.trim());
      if (marker.startsWith(MARKER)) markStarted();
    },
  });

  try {
    await launcher.initialize({}, ['/repo/test/one.test.js']);
    const session = launcher.startSession('session-1', 'http://localhost:8000/test/one.test.js?wtr-session=abc');
    await markerStarted;
    await writeFile(acknowledgementPath(readyDirectory, 'session-1'), 'ready:test-token:c2Vzc2lvbi0x');
    await session;

    await launcher.stopSession('unknown-session');
    await launcher.stopSession('session-1');
    await launcher.stopSession('session-1');

    assert.deepEqual(output.filter((line) => line.startsWith(STOP_MARKER)), [
      `${STOP_MARKER}test-token:c2Vzc2lvbi0x`,
    ]);
    assert.equal(launcher.isActive('session-1'), false);
  } finally {
    await launcher.stop();
    await rm(directory, { recursive: true, force: true });
  }
});

test('rejects an empty resolved test-file list', { concurrency: false }, async () => {
  const launcher = await createLauncher('/tmp/wtr-unused-ready');
  await assert.rejects(launcher.initialize({}, []), /at least one resolved test file/);
});

test('rejects remote session URLs before signaling the IDE', { concurrency: false }, async () => {
  const launcher = await createLauncher('/tmp/wtr-unused-ready');
  await launcher.initialize({}, ['/repo/test/one.test.js']);
  await assert.rejects(launcher.startSession('session-1', 'https://example.com/test.js'), /loopback/);
});

test('fails startup when the IDE reports a debugger launch failure', { concurrency: false }, async () => {
  const directory = await mkdtemp(path.join(os.tmpdir(), 'wtr-ide-launcher-'));
  const readyDirectory = path.join(directory, 'ready');
  await mkdir(readyDirectory);
  let markStarted;
  const markerStarted = new Promise((resolve) => { markStarted = resolve; });
  const output = [];
  const launcher = await createLauncher(readyDirectory, {
    writeSessionMarker: (marker) => {
      output.push(marker.trim());
      if (marker.startsWith(MARKER)) markStarted();
    },
  });

  try {
    await launcher.initialize({}, ['/repo/test/one.test.js']);
    const session = launcher.startSession('session-1', 'http://127.0.0.1:8000/test.js');
    await markerStarted;
    await writeFile(acknowledgementPath(readyDirectory, 'session-1'), 'error:test-token:c2Vzc2lvbi0x:IDE debugger failed');
    await assert.rejects(session, /IDE debugger failed/);
  } finally {
    await launcher.stop();
    await rm(directory, { recursive: true, force: true });
  }
});

test('reports startup timeout if the IDE does not acknowledge the session', { concurrency: false }, async () => {
  const directory = await mkdtemp(path.join(os.tmpdir(), 'wtr-ide-launcher-'));
  const readyDirectory = path.join(directory, 'ready');
  await mkdir(readyDirectory);
  const launcher = await createLauncher(readyDirectory, { startupTimeoutMs: 30 });

  try {
    await launcher.initialize({}, ['/repo/test/one.test.js']);
    await assert.rejects(
      launcher.startSession('session-1', 'http://127.0.0.1:8000/test.js'),
      /did not start within/,
    );
  } finally {
    await launcher.stop();
    await rm(directory, { recursive: true, force: true });
  }
});

test('stops a pending startup when WTR ends', { concurrency: false }, async () => {
  const directory = await mkdtemp(path.join(os.tmpdir(), 'wtr-ide-launcher-'));
  const readyDirectory = path.join(directory, 'ready');
  await mkdir(readyDirectory);
  let markStarted;
  const markerStarted = new Promise((resolve) => { markStarted = resolve; });
  const output = [];
  const launcher = await createLauncher(readyDirectory, {
    writeSessionMarker: (marker) => {
      output.push(marker.trim());
      if (marker.startsWith(MARKER)) markStarted();
    },
  });

  try {
    await launcher.initialize({}, ['/repo/test/one.test.js']);
    const session = launcher.startSession('session-1', 'http://127.0.0.1:8000/test.js');
    await markerStarted;
    await launcher.stop();
    await assert.rejects(session, /stopped before the debugger started/);
    assert.deepEqual(output.filter((line) => line.startsWith(STOP_MARKER)), [
      `${STOP_MARKER}test-token:c2Vzc2lvbi0x`,
    ]);
    assert.deepEqual(output.filter((line) => line.startsWith(RUN_STOP_MARKER)), [
      `${RUN_STOP_MARKER}test-token`,
    ]);
    await launcher.stop();
    assert.equal(output.filter((line) => line.startsWith(RUN_STOP_MARKER)).length, 1);
  } finally {
    await launcher.stop();
    await rm(directory, { recursive: true, force: true });
  }
});