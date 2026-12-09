# Intellij-plugin-wtr

[![Twitter Follow](https://img.shields.io/badge/follow-%40JBPlatform-1DA1F2?logo=twitter)](https://twitter.com/JBPlatform)
[![Developers Forum](https://img.shields.io/badge/JetBrains%20Platform-Join-blue)][jb:forum]

## Connect repository to GitHub

1. [Create a new repository](https://github.com/new) on GitHub.
2. Run the following commands to initialize and push this project to the repository created in step
   1:

```bash
git init
git add .
git commit -m "Initial commit"
git branch -M main
git remote add origin https://github.com/ <username >/ <repository >.git
git push -u origin main
```

3. Configure
   publishing [secrets](https://docs.github.com/en/actions/security-guides/encrypted-secrets) in the
   GitHub repository settings:

| Secret                 | Description                                                                                                |
|------------------------|------------------------------------------------------------------------------------------------------------|
| `PUBLISH_TOKEN`        | JetBrains Marketplace token — [generate here](https://plugins.jetbrains.com/author/me/tokens)              |
| `CERTIFICATE_CHAIN`    | Plugin signing certificate chain ([docs](https://plugins.jetbrains.com/docs/intellij/plugin-signing.html)) |
| `PRIVATE_KEY`          | Plugin signing private key                                                                                 |
| `PRIVATE_KEY_PASSWORD` | Password for the private key                                                                               |

## Overview

This repository implements an IntelliJ Platform plugin.

## WTR test tree

Web Test Runner runs use the IDE test console and a bundled TeamCity reporter. The reporter is attached through a temporary config file for static configurations, preserving configured reporters and WTR's default console reporter; the project config is not rewritten. WTR configuration files that export a function, define external group-config files, or override reporters inside a group cannot be safely wrapped automatically. For those configurations, copy the bundled [`reporter.cjs`](src/main/resources/reporter.cjs) into the project and add it to the WTR `reporters` array:

```js
import { defaultReporter } from '@web/test-runner';
import createTeamCityReporter from './wtr-ide-reporter.cjs';

export default {
  // Keep the rest of the existing WTR configuration.
  reporters: [defaultReporter(), createTeamCityReporter()],
};
```

The bundled reporter resource is `src/main/resources/reporter.cjs`. It reports completed test runs (not incremental per-file progress), including nested suites, browser/file labels, skipped tests, test failures and session errors. WTR's watch-menu redisplay hook is intentionally not used, so older sessions are not replayed into the test tree.

## Code coverage

Choose **Run with Coverage** from the IDE's Run menu to collect and display WTR coverage, including covered and uncovered lines in the editor. The plugin enables coverage for that run and imports a separate LCOV file into the IDE's JavaScript coverage view without changing the project's `coverageConfig`, thresholds, report directory, or configured reporters. Ordinary Run and Debug preserve the project's coverage setting; remove any `--coverage` additional argument when using the IDE action. Previously saved coverage-selector values are ignored.

Coverage collection depends on the WTR browser and project setup. WTR's native instrumentation requires its Chromium/Puppeteer launcher; other browsers need project-configured instrumentation. The IDE Debug launcher does not expose Chromium coverage collection, so use **Run with Coverage** with a coverage-capable WTR launcher. If WTR produces no LCOV data, the IDE shows a warning. Editor markers are covered by a platform test, but live Coverage tool-window and editor rendering have not been manually verified.

## Watch mode

The run configuration's **Watch** checkbox is off by default and overrides the WTR config, preventing an unsolicited watch session. Select it to keep the run active and rerun tests when files change. Watch runs use an IDE pseudo-terminal because WTR requires a TTY; ordinary runs remain pipe-based. The temporary config bridge applies this choice without changing the project's configuration, and the reporter processes each completed rerun once without replaying results from previous cycles.

## Debugging in external Chrome

The run configuration's **Debug** action uses a normal WTR browser session and the IDE's JavaScript debugger. This is the default Debug workflow; no experimental option is needed. WTR's normal reporter remains active, so completed results appear in the IDE test tree. The plugin temporarily disables Watch for Debug without changing the saved checkbox, and uses the IDE-selected JavaScript-debug browser. Only loopback WTR session URLs are accepted.

The plugin opens each WTR session URL in its own IDE JavaScript Debug session. Multiple test files run sequentially: the next browser session starts after the IDE reports that the previous debugger started or failed. The generated per-run configuration waits for a token- and session-specific startup acknowledgement, and Debug raises WTR's test-start and test-finish timers to `2147483647` ms. Browser/debugger startup remains bounded, and test-framework-specific timeouts can still expire while paused. The project's WTR configuration is not rewritten.

The run configuration also offers an opt-in **Emulate Chrome focus during Debug** setting. When selected, the IDE debugger opens a blank page, enables Chrome focus emulation through its existing debugger connection, and only then navigates to the WTR test session. This can help tests that depend on the page being focused while the IDE is active; it does not focus a particular element, and ordinary Run behavior is unchanged. The setting requires a Chrome DevTools-compatible IDE browser; unsupported browsers fail the Debug startup rather than silently skipping emulation.

The IDE browser launcher requires **Browser** to remain **Use WTR configuration** and does not support configured browser launchers, WTR groups, or custom `testRunnerHtml`; conflicting browser, group, or `--manual` arguments are rejected rather than silently ignored. Debug also warns when a recognized esbuild target is not `esnext`, because syntax transforms can shift breakpoint locations. Setting the applicable target to `esnext` avoids esbuild syntax transforms, but TypeScript/JSX and unrecognized custom transforms may still affect source locations.

When WTR finishes a test session, the plugin requests closure of that session's Chrome browser through the IDE debugger connection, falling back to closing its page when the browser-level command is unavailable. It then stops the matching debugger and removes its Run content. The close request has a bounded fallback so a missing browser acknowledgement cannot leave the IDE session running; WTR's final launcher shutdown also closes any remaining owned sessions. Stopping the WTR run remains a fallback if a window stays open. Launcher and lifecycle tests cover the requested close and ownership sequence, but actual Chrome-window closure has not yet been verified in a live IDE session. A startup failure or timeout fails the run rather than silently switching to a different browser. WTR's `--debug` option only enables diagnostic logging; it is not the IDE debugger.

## Rerunning failed tests and snapshots

Use the IDE's **Rerun Failed Tests** action in the WTR test console to rerun the source files containing failed tests. WTR does not provide a framework-independent individual-test filter, so every test in each selected file runs again. Failed suite containers are resolved from their failed descendants; the action refuses to run when an independent failure has no resolvable file, a test group or additional arguments could broaden selection, or the WTR config uses groups or a different `rootDir`.

After selecting files, the IDE shows a balloon explaining the whole-file scope. Choose **Don't show again** in the balloon to suppress that notice for the current project. Snapshot updates remain opt-in: the **Update snapshots (--update-snapshots)** run-configuration checkbox controls both regular runs and failed-file reruns. If enabled, snapshots for passing tests in the rerun files may also be updated.

## Mocha gutter actions

Use the IDE's JavaScript/Mocha gutter actions to run WTR from a `describe()` or `it()` declaration. Because WTR does not provide a framework-independent individual-test filter, each action runs the whole file and reuses the same run configuration for that file. Nested suite and individual test actions show a dismissible whole-file notice; top-level `describe()` actions do not.

File-scoped runs may be rejected if configured groups, a conflicting `rootDir`, or additional CLI arguments prevent reliable file selection. Snapshot updates, when enabled, apply to the whole file. Gutter debugging is not supported.

## Plugin structure

A generated project contains the following content structure:

```
.
├── .github/                GitHub Workflows, issue templates, and Dependabot configuration
├── .run/                   Predefined Run/Debug Configurations
├── gradle
│   ├── wrapper/            Gradle Wrapper
│   ├── libs.versions.toml  Version catalog
├── src                     Plugin sources
│   └── main
│       ├── kotlin/         Kotlin production sources
│       └── resources/      Plugin resources
│           ├── META-INF/   Plugin configuration file and logo
│           └── messages/   Message bundles
├── .gitignore              Git ignoring rules
├── build.gradle.kts        Gradle build configuration
├── gradle.properties       Gradle configuration properties
├── gradlew                 *nix Gradle Wrapper script
├── gradlew.bat             Windows Gradle Wrapper script
├── README.md               This file
└── settings.gradle.kts     Gradle project settings
```

In addition to the configuration files, the most crucial part is the `src` directory, which contains
our implementation and the manifest for our plugin – [plugin.xml][file:plugin.xml].

> [!NOTE]
> To use Java in your plugin, create the `/src/main/java` directory.

The plugin logo is placed in `src/main/resources/META-INF/pluginIcon.svg`.
See [Plugin Logo][docs:logo] for more information and logo requirements.

## Build script

The [build.gradle.kts][file:build.gradle.kts] is the core of the project definition.
It applies three Gradle plugins:

| Plugin                            | Description                                                                      |
|-----------------------------------|----------------------------------------------------------------------------------|
| `org.jetbrains.kotlin.jvm`        | Adds Kotlin support                                                              |
| `org.jetbrains.changelog`         | Simplifies patching the [CHANGELOG.md][file:CHANGELOG.md] file                   |
| `org.jetbrains.intellij.platform` | The [IntelliJ Platform Gradle Plugin][docs:intellij-platform-gradle-plugin-docs] |

The `intellijPlatform` dependencies block selects the IDE to compile against:

```kotlin
intellijIdea("2026.2.5.1")
```

See [Target Versions][docs:target-version] for more information.

The `intellijPlatform` dependencies block also contains a dependency on the platform testing
framework:

```kotlin
testFramework(TestFrameworkType.Platform)
```

See [Testing][docs:testing] for more information

## Plugin configuration file

The plugin configuration file is a [plugin.xml][file:plugin.xml] file located in the
`src/main/resources/META-INF` directory.
It provides general information about the plugin, its dependencies, extensions, and listeners.

You can read more about this file in the [Plugin Configuration File][docs:plugin.xml] section of our
documentation.

### Plugin ID and name

Generated plugin ID and name may require adjustment.

These values are generated based on _Group ID_ and _Artifact ID_ provided in the IDE Plugin wizard.
It is recommended to review `<id>` and `<name>` elements in the plugin.xml file, and adjust them if
needed.

Please note that Gradle properties `rootProject.name` and `project.group` don't need to match the
`<id>` and `<name>` elements.
There is no IntelliJ Platform-related reason they should as they serve different functions.

## Predefined Run/Debug configurations

Within the default project structure, there is a `.run` directory provided containing predefined
*Run/Debug configurations* that expose corresponding Gradle tasks:

| Configuration name  | Description                                                                                                                                                                           |
|---------------------|---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Run IDE with Plugin | Runs [`:runIde`][docs:intellij-platform-gradle-plugin-runIde] IntelliJ Platform Gradle Plugin task. Use the *Debug* icon for plugin debugging.                                        |
| Run Tests           | Runs [`:check`][gradle:lifecycle-tasks] Gradle task.                                                                                                                                  |
| Run Verifications   | Runs [`:verifyPlugin`][docs:intellij-platform-gradle-plugin-verifyPlugin] IntelliJ Platform Gradle Plugin task to check the plugin compatibility against the specified IntelliJ IDEs. |

> [!NOTE]
> You can find the logs from the running task in the `idea.log` tab.

## Publishing the plugin

> [!TIP]
> Make sure to follow all guidelines listed in [Publishing a Plugin][docs:publishing] to follow all
recommended and required steps.

Releasing a plugin to [JetBrains Marketplace](https://plugins.jetbrains.com) is a straightforward
operation that uses the `publishPlugin` Gradle task provided by
the [intellij-platform-gradle-plugin][docs:intellij-platform-gradle-plugin-docs].

You can also upload the plugin to
the [JetBrains Plugin Repository](https://plugins.jetbrains.com/plugin/upload) manually via UI.

## GitHub Integration

### GitHub Actions

The project includes [GitHub Actions][https://docs.github.com/en/actions] workflows for automated
CI/CD:

| Workflow                                 | Trigger        | Description                                                     |
|------------------------------------------|----------------|-----------------------------------------------------------------|
| [Build](.github/workflows/build.yml)     | Push / PR      | Builds, tests, and verifies the plugin; creates a draft release |
| [Release](.github/workflows/release.yml) | GitHub Release | Publishes the plugin to JetBrains Marketplace                   |

### GitHub issue templates

The project includes GitHub issue templates:

- [Bug Report](.github/ISSUE_TEMPLATE/bug-report.yml)
- [Feature Request](.github/ISSUE_TEMPLATE/feature-request.yml)

See [Syntax for issue forms](https://docs.github.com/en/communities/using-templates-to-encourage-useful-issues-and-pull-requests/syntax-for-issue-forms).

### Dependabot

[Dependabot configuration](.github/dependabot.yml) file enables tracking outdated or vulnerable
dependencies.

## Useful links

- [IntelliJ Platform SDK Plugin SDK][docs]
- [IntelliJ Platform Gradle Plugin Documentation][docs:intellij-platform-gradle-plugin-docs]
- [IntelliJ Platform Explorer][jb:ipe]
- [JetBrains Marketplace Quality Guidelines][jb:quality-guidelines]
- [IntelliJ Platform UI Guidelines][jb:ui-guidelines]
- [JetBrains Marketplace Paid Plugins][jb:paid-plugins]
- [IntelliJ SDK Code Samples][gh:code-samples]

[docs]: https://plugins.jetbrains.com/docs/intellij
[docs:plugin.xml]: https://plugins.jetbrains.com/docs/intellij/plugin-configuration-file.html?from=IJPluginReadmeFile
[docs:publishing]: https://plugins.jetbrains.com/docs/intellij/publishing-plugin.html?from=IJPluginReadmeFile
[docs:intellij-platform-gradle-plugin-docs]: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin.html?from=IJPluginReadmeFile
[docs:intellij-platform-gradle-plugin-runIde]: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-tasks.html?from=IJPluginReadmeFile#runIde
[docs:intellij-platform-gradle-plugin-verifyPlugin]: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-tasks.html?from=IJPluginReadmeFile#verifyPlugin
[docs:logo]: https://plugins.jetbrains.com/docs/intellij/plugin-icon-file.html?from=IJPluginReadmeFile
[docs:target-version]: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-dependencies-extension.html?from=IJPluginReadmeFile#target-versions
[docs:testing]: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-dependencies-extension.html?from=IJPluginReadmeFile#testing

[file:build.gradle.kts]: ./build.gradle.kts
[file:CHANGELOG.md]: ./CHANGELOG.md
[file:gradle.properties]: ./gradle.properties
[file:plugin.xml]: ./src/main/resources/META-INF/plugin.xml

[gh:code-samples]: https://github.com/JetBrains/intellij-sdk-code-samples

[gradle:lifecycle-tasks]: https://docs.gradle.org/current/userguide/java_plugin.html#lifecycle_tasks

[jb:github]: https://github.com/JetBrains/.github/blob/main/profile/README.md
[jb:forum]: https://platform.jetbrains.com/
[jb:quality-guidelines]: https://plugins.jetbrains.com/docs/marketplace/quality-guidelines.html
[jb:paid-plugins]: https://plugins.jetbrains.com/docs/marketplace/paid-plugins-marketplace.html
[jb:ipe]: https://jb.gg/ipe
[jb:ui-guidelines]: https://jetbrains.github.io/ui
