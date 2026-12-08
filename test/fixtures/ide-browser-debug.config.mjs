import { fileURLToPath } from 'node:url';
import createIdeBrowserLauncher from '../../src/main/resources/ide-browser-launcher.mjs';
import createTeamCityReporter from '../../src/main/resources/reporter.cjs';

export default {
  rootDir: fileURLToPath(new URL('.', import.meta.url)),
  files: [
    fileURLToPath(new URL('ide-browser-debug.test.js', import.meta.url)),
    fileURLToPath(new URL('ide-browser-debug-second.test.js', import.meta.url)),
  ],
  reporters: [createTeamCityReporter()],
  browsers: [createIdeBrowserLauncher({
    token: process.env.WTR_IDE_LAUNCHER_TOKEN,
    readyDirectory: process.env.WTR_IDE_LAUNCHER_READY_DIRECTORY,
    startupTimeoutMs: 30000,
  })],
  watch: false,
};