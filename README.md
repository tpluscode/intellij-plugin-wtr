# Web Test Runner for JetBrains IDEs

Run [Web Test Runner (WTR)](https://modern-web.dev/docs/test-runner/overview/) from WebStorm or IntelliJ IDEA Ultimate. The plugin provides run configurations, an IDE test tree, watch mode, browser debugging, and IDE coverage integration.

## Get started

Install `@web/test-runner` and the browser launcher your project uses in the project. In the IDE, create a **Web Test Runner** run configuration and set its working directory. The editable **WTR entry script** dropdown discovers installed entry scripts when the configuration opens, when the working directory changes, and when you open the dropdown. It preselects the installation closest to the working directory, including hoisted ancestor `node_modules`; use **Refresh** to rescan or type a custom path. If no installation is found, the field stays blank and the run reports the missing entry script when started. Leave **WTR config** empty to use WTR's normal config discovery.

Configure the IDE-managed Node interpreter, `NODE_OPTIONS`, optional config path, test files or globs, group, browser, and additional arguments. Open the **Test group** dropdown to load and refresh groups from the selected WTR config. This evaluates its JavaScript in the background only for trusted projects; manually entered group names are retained when loading fails or the config cannot be read. Browser choices are WTR config, Puppeteer, or Playwright Chromium, Firefox, and WebKit. The WTR run-configuration template supplies defaults for new configurations; it does not update configurations already created. Share project-specific configurations as project files, and keep machine-specific paths and credentials local.

Keep plugins, middleware, custom launchers, reporters, framework setup, and advanced coverage settings in `web-test-runner.config.*`. The IDE applies per-run overrides through a temporary configuration and does not rewrite the project config. When a dedicated field is set, do not repeat the same option in additional arguments.

## Features

### Test results and reruns

Run results appear in the IDE test tree with nested suites, passed/failed/skipped tests, session errors, and browser/file labels. File roots are relative to the common ancestor of files in the run; double-clicking a result navigates to its test declaration when it can be resolved, otherwise to the file. Results are reported after a WTR run completes, not incrementally per file.

The IDE's **Rerun Failed Tests** action reruns the files containing failures. WTR has no framework-independent individual-test filter, so every test in each selected file runs. It refuses selections it cannot safely narrow, including unresolved failures and incompatible group or `rootDir` settings.

Editor gutter actions can start WTR from `describe()` or `it()`. They reuse one run configuration per file, and run the whole file.

**Update snapshots (`--update-snapshots`)** is off by default. When enabled for a normal run, failed-file rerun, or gutter run, it can update snapshots for passing tests in the same file too.

### Watch

The **Watch** checkbox is off by default and explicitly disables watch even if the WTR config enables it. Select it to keep the process running and rerun tests after changes.

### Debug

Use the run configuration's **Debug** action to start a normal WTR test session in the IDE's JavaScript debugger. Test results continue through WTR's regular reporter. The IDE launches external browser sessions. Multi-file sessions start sequentially, and Debug temporarily disables Watch without changing the saved setting.

**Emulate Chrome focus during Debug** is an optional setting for focus-dependent tests, such as when awaiting `blur` events.

When a WTR session ends, the plugin requests closure of its owned Chrome browser, stops the matching IDE JavaScript Debug session, and removes that session's IDE Debug tab. This does not close the main WTR Run tab, and browser or Debug tabs may still remain open; stop the WTR run to close them. Automatic browser and Debug-tab closure has not been verified in a live IDE session. WTR's `--debug` option only enables diagnostic logging; it is not IDE breakpoint debugging.

### Coverage

Choose **Run with Coverage** to collect LCOV for IDE coverage data and covered/uncovered editor lines. The plugin creates a separate per-run report without changing the project's coverage reports or thresholds. WTR's native instrumentation requires a compatible Chromium/Puppeteer setup; other browsers need project-configured instrumentation. Debug does not collect this coverage. Remove `--coverage` from additional arguments when using the IDE action.

## Configuration limitations

Automatic test-tree integration wraps a static object-exporting WTR config and preserves configured reporters. It cannot safely wrap a function-exporting config, a string/external group config, group-specific reporters, or a non-array `reporters` value. If wrapping is rejected, add the bundled [`reporter.cjs`](src/main/resources/reporter.cjs) to the WTR `reporters` array in your project config, keeping any reporters you already use. Multiple discovered config files require selecting one explicitly; use the dedicated config field rather than `--config` in additional arguments.

File-scoped reruns and gutter runs can also be rejected when groups, a conflicting `rootDir`, or additional arguments prevent safe file selection. Browser selection and explicit browser-launcher arguments must not conflict. These checks fail closed instead of silently running a broader selection.

## Development and releases

Run tests and build for either supported IDE with:

```bash
./gradlew test buildPlugin -PplatformType=WS
./gradlew test buildPlugin -PplatformType=IU
node --test test/*.test.cjs
```

The [Build workflow](.github/workflows/build.yml) runs on `master` pushes and pull requests to build, test, and verify the plugin. The [Release Please workflow](.github/workflows/release-please.yml) opens release pull requests from conventional commits and creates a GitHub release when one is merged, calculating versions from the unreleased `0.0.0` baseline. It then calls the reusable [Publish workflow](.github/workflows/publish.yml) to publish the plugin and upload the distribution. Configure an existing Marketplace listing and these repository secrets before releasing; signing secrets are needed only when signing the plugin:

| Secret | Purpose |
| --- | --- |
| `PUBLISH_TOKEN` | JetBrains Marketplace publishing token |
| `CERTIFICATE_CHAIN` | Plugin signing certificate chain |
| `PRIVATE_KEY` | Plugin signing private key |
| `PRIVATE_KEY_PASSWORD` | Private-key password |
