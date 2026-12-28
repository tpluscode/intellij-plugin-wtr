# Web Test Runner (WTR) for JetBrains IDEs

<p align="center">
  <img src="src/main/resources/META-INF/pluginIcon.svg" alt="Web Test Runner plugin icon" width="128">
</p>

<p align="center">
  <a href="https://plugins.jetbrains.com/plugin/37236-web-test-runner-wtr-"><img src="https://img.shields.io/jetbrains/plugin/v/37236-web-test-runner-wtr.svg?label=JetBrains%20Marketplace" alt="JetBrains Marketplace version"></a>
</p>

Run [Web Test Runner (WTR)](https://modern-web.dev/docs/test-runner/overview/) tests from IntelliJ IDEA (Community or Ultimate) or WebStorm. Configure and run tests in the IDE, inspect results in its test tree, and use watch mode. With the relevant JavaScript plugins installed, you can also debug browser tests and view coverage in the editor.

## Features

- **Native run configurations:** Choose test files or globs, a test group, browser, WTR config, and additional arguments without editing your project config.
- **IDE test results:** Browse suites and passed, failed, and skipped tests; navigate from a result to its test declaration or file.
- **Failed-file reruns:** Rerun test files containing failures.
- **Watch mode:** Keep WTR running and rerun tests as files change.
- **Editor gutter actions:** Launch WTR from `describe()` and `it()`. Requires the JavaScript plugin.
- **Browser debugging:** Start a WTR session with the IDE JavaScript debugger. Requires the JavaScript and JavaScript Debugger plugins.
- **IDE coverage:** Collect LCOV and see covered and uncovered lines in the editor. Requires the JavaScript plugin and compatible project instrumentation.

Run configurations, test results, failed-file reruns, and watch mode are available in IntelliJ IDEA Community Edition. Editor gutter actions, browser debugging, and IDE coverage rely on JavaScript plugins and are unavailable in the classic Community distribution. In the unified IntelliJ IDEA distribution, including its free edition, availability depends on which JavaScript plugins are available and enabled.

## Install and get started

1. Install the plugin from the [JetBrains Marketplace](https://plugins.jetbrains.com/plugin/37236-web-test-runner-wtr-) (search for **Web Test Runner (WTR)** in the IDE's Plugins settings).
2. Install `@web/test-runner` and the browser launcher used by your project.
3. Create a **Web Test Runner** run configuration, set its working directory, and run it.

The **WTR entry script** field discovers installed entry scripts when the configuration opens, when its working directory changes, and when you open the dropdown. It selects the installation closest to the working directory, including one in a hoisted ancestor `node_modules`. Use **Refresh** to rescan, or enter a custom path. If no installation is found, the field stays blank and the run reports the missing entry script when started.

Leave **WTR config** empty to use WTR's normal config discovery. Keep plugins, middleware, custom launchers, reporters, framework setup, and advanced coverage settings in `web-test-runner.config.*`; the IDE applies per-run overrides using a temporary config and does not rewrite your project config.

## Configure a run

Run configurations let you set:

| Setting | Details |
| --- | --- |
| Node.js executable | Defaults to `node` on `PATH`. If Node.js is not on `PATH`, provide an absolute or project-relative executable path. |
| `NODE_OPTIONS` | Set Node.js options for this run. |
| WTR config | Select a config explicitly when needed; otherwise WTR uses its normal config discovery. |
| Test files | Enter files or globs to run. |
| Test group | Open the dropdown to load or refresh groups from the selected WTR config. Loading evaluates its JavaScript in the background only for trusted projects, and the open dropdown refreshes when loading finishes. If runner discovery completes during a load, the groups are retried with the discovered runner. Manually entered groups are retained if loading fails or the config cannot be read. |
| Browser | Use the WTR config, Puppeteer, or Playwright with Chromium, Firefox, or WebKit. |
| Additional arguments | Pass other WTR options. When a dedicated field is set, do not repeat the same option here. |

The WTR run-configuration template supplies defaults for new configurations; it does not update existing ones. Share project-specific configurations as project files, and keep machine-specific paths and credentials local.

## Run, rerun, and watch tests

Results appear in the IDE test tree with nested suites, passed/failed/skipped tests, session errors, and browser/file labels. File roots are relative to the common ancestor of files in the run. Double-clicking a result navigates to its test declaration when it can be resolved, or to the file otherwise. Results are reported after a WTR run completes, not incrementally per file.

The IDE's **Rerun Failed Tests** action reruns files containing failures. WTR has no framework-independent individual-test filter, so all tests in each selected file run. For inline groups, the plugin narrows each matching group's files to the selected files and retains configured group settings. A configured default group is narrowed only when top-level `files` originally defined one. The plugin refuses unresolved selections, files that match no configured group, and incompatible `rootDir` settings.

![Web Test Runner editor gutter icon](src/main/resources/icons/wtr.png) Editor gutter actions can start WTR from `describe()` or `it()`. They reuse one run configuration per file and run the whole file. **Update snapshots (`--update-snapshots`)** is off by default; when enabled for a normal run, failed-file rerun, or gutter run, it can update snapshots for passing tests in the same file too.

The **Watch** checkbox is off by default and explicitly disables watch even if the WTR config enables it. Select it to keep the process running and rerun tests after changes.

## Debugging and coverage

### Debug

When the JavaScript and JavaScript Debugger plugins are available, use the run configuration's **Debug** action to start a normal WTR test session in the IDE's JavaScript debugger. Test results continue through WTR's regular reporter, and the IDE launches external browser sessions. Multi-file sessions start sequentially. Debug temporarily disables Watch without changing the saved setting. The generated Debug config omits WTR `groups`, so group-specific file patterns and options do not apply; group-only configs should set top-level `files` or select files in the run configuration.

**Emulate Chrome focus during Debug** is an optional setting for focus-dependent tests, such as when awaiting `blur` events. When a WTR session ends, the plugin requests closure of its owned Chrome browser, stops the matching IDE JavaScript Debug session, and removes that session's IDE Debug tab. This does not close the main WTR Run tab, and browser or Debug tabs may still remain open; stop the WTR run to close them. Automatic browser and Debug-tab closure has not been verified in a live IDE session. WTR's `--debug` option only enables diagnostic logging; it is not IDE breakpoint debugging.

### Coverage

When the JavaScript plugin is available, choose **Run with Coverage** to collect LCOV for IDE coverage data and covered/uncovered editor lines. The plugin creates a separate per-run report without changing the project's coverage reports or thresholds. WTR's native instrumentation requires a compatible Chromium/Puppeteer setup; other browsers need project-configured instrumentation. Debug does not collect this coverage. Remove `--coverage` from additional arguments when using the IDE action.

## Configuration limitations

Automatic test-tree integration wraps a static object-exporting WTR config and preserves configured reporters. It cannot safely wrap a function-exporting config, a string/external group config, group-specific reporters, or a non-array `reporters` value. If wrapping is rejected, add the bundled [`reporter.cjs`](src/main/resources/reporter.cjs) to the WTR `reporters` array in your project config, keeping any reporters you already use. Multiple discovered config files require selecting one explicitly; use the dedicated config field rather than `--config` in additional arguments.

File-scoped reruns and gutter runs support inline group configurations, but not external group-config globs or group-specific reporters. A conflicting `rootDir`, an unmatched selected file, or additional arguments that prevent safe file selection are rejected. Browser selection and explicit browser-launcher arguments must not conflict. These checks fail closed instead of silently running a broader selection.

## Development and releases

Run tests and build for WebStorm or IntelliJ IDEA with:

```bash
./gradlew test buildPlugin -PplatformType=WS
./gradlew test buildPlugin -PplatformType=IU
./gradlew verifyPlugin
node --test test/*.test.cjs
```

Plugin verification targets the unified IntelliJ IDEA distribution (including its free edition) and WebStorm at the configured platform version.

The [Build workflow](.github/workflows/build.yml) runs on `master` pushes and pull requests. After a successful Build for a push to `master`, the [Release Please workflow](.github/workflows/release-please.yml) opens release pull requests from conventional commits and creates a GitHub release when one is merged, calculating versions from the unreleased `0.0.0` baseline. It then calls the reusable [Publish workflow](.github/workflows/publish.yml) to publish the plugin and upload the distribution. Configure an existing Marketplace listing and these repository secrets before releasing; signing secrets are needed only when signing the plugin:

| Secret | Purpose |
| --- | --- |
| `PUBLISH_TOKEN` | JetBrains Marketplace publishing token |
| `CERTIFICATE_CHAIN` | Plugin signing certificate chain |
| `PRIVATE_KEY` | Plugin signing private key |
| `PRIVATE_KEY_PASSWORD` | Private-key password |
