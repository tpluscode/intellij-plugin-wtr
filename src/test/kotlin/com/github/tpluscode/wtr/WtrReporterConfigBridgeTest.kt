package com.github.tpluscode.wtr

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WtrReporterConfigBridgeTest {
    @Test
    fun `wraps static config without modifying it and removes temporary files`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        val userConfig = workingDirectory.resolve("web-test-runner.config.mjs")
        val originalConfig = "export default { reporters: [] };"
        Files.writeString(userConfig, originalConfig)
        val bridge = WtrReporterConfigBridge.create(workingDirectory, "", "")
        val generatedConfig = Files.readString(bridge.configFile)

        assertTrue(generatedConfig.contains(userConfig.toUri().toASCIIString()))
        assertTrue(generatedConfig.contains("reporters.push(createTeamCityReporter({"))
        assertTrue(generatedConfig.contains("...config, watch: false, reporters"))
        assertTrue(Files.exists(bridge.configFile))
        assertTrue(Files.readString(userConfig) == originalConfig)

        bridge.close()

        assertFalse(Files.exists(bridge.configFile))
        deleteDirectory(workingDirectory)
    }

    @Test
    fun `debug config reports the effective WTR source root`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        val userConfig = workingDirectory.resolve("web-test-runner.config.mjs")
        Files.writeString(userConfig, "export default { reporters: [] };")

        fun assertSourceRoot(additionalArguments: String, expectedRoot: Path) {
            val bridge = WtrReporterConfigBridge.create(
                workingDirectory,
                "",
                additionalArguments,
                debugMode = true,
            )
            try {
                runNode(bridge.configFile, "await import(process.env.WTR_GENERATED_CONFIG_URL);")
                assertEquals(
                    expectedRoot.toAbsolutePath().normalize().toString(),
                    Files.readString(checkNotNull(bridge.ideBrowserLauncherSourceRootFile)),
                )
            } finally {
                bridge.close()
            }
        }

        try {
            assertSourceRoot("", workingDirectory)

            Files.writeString(userConfig, "export default { rootDir: '../config-root', reporters: [] };")
            assertSourceRoot("", workingDirectory.resolve("../config-root"))
            assertSourceRoot("--root-dir ../cli-root", workingDirectory.resolve("../cli-root"))
        } finally {
            deleteDirectory(workingDirectory)
        }
    }

    @Test
    fun `watch checkbox always overrides the config without modifying it`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        val userConfig = workingDirectory.resolve("web-test-runner.config.mjs")
        val originalConfig = "export default { watch: true, reporters: [] };"
        Files.writeString(userConfig, originalConfig)

        val enabledBridge = WtrReporterConfigBridge.create(workingDirectory, "", "", watchOverride = true)
        val enabledConfig = Files.readString(enabledBridge.configFile)
        assertTrue(enabledConfig.contains("watch: true"))
        runNode(enabledBridge.configFile, """
            import assert from 'node:assert/strict';
            const config = (await import(process.env.WTR_GENERATED_CONFIG_URL)).default;
            assert.equal(config.watch, true);
        """.trimIndent())
        enabledBridge.close()

        val disabledBridge = WtrReporterConfigBridge.create(workingDirectory, "", "", watchOverride = false)
        val disabledConfig = Files.readString(disabledBridge.configFile)
        assertTrue(disabledConfig.contains("watch: false"))
        assertTrue(Files.readString(userConfig) == originalConfig)
        runNode(disabledBridge.configFile, """
            import assert from 'node:assert/strict';
            const config = (await import(process.env.WTR_GENERATED_CONFIG_URL)).default;
            assert.equal(config.watch, false);
        """.trimIndent())
        disabledBridge.close()

        val defaultBridge = WtrReporterConfigBridge.create(workingDirectory, "", "")
        val defaultConfig = Files.readString(defaultBridge.configFile)
        assertTrue(defaultConfig.contains("watch: false"))
        runNode(defaultBridge.configFile, """
            import assert from 'node:assert/strict';
            const config = (await import(process.env.WTR_GENERATED_CONFIG_URL)).default;
            assert.equal(config.watch, false);
        """.trimIndent())
        defaultBridge.close()
        deleteDirectory(workingDirectory)
    }

    @Test
    fun `IDE coverage run gets a separate LCOV path while normal runs preserve WTR coverage`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        val userConfig = workingDirectory.resolve("web-test-runner.config.mjs")
        val reporterPath = workingDirectory.resolve("reporter.cjs")
        checkNotNull(javaClass.getResourceAsStream("/reporter.cjs")).use { input -> Files.copy(input, reporterPath) }
        val originalConfig = "import createTeamCityReporter from '${reporterPath.toUri()}'; export default { coverage: true, coverageConfig: { reportDir: 'project-report', reporters: ['text'], threshold: { lines: 80 } }, reporters: [createTeamCityReporter()] };"
        Files.writeString(userConfig, originalConfig)
        val enabledBridge = WtrReporterConfigBridge.create(
            workingDirectory,
            "",
            "",
            coverageOverride = true,
        )

        try {
            val reportPath = checkNotNull(enabledBridge.coverageReportPath)
            assertTrue(reportPath.toString().endsWith("coverage/lcov.info"))
            assertTrue(enabledBridge.coverageExpected)
            val generatedConfig = Files.readString(enabledBridge.configFile)
            assertTrue(generatedConfig.contains("coverage: true"))
            assertTrue(generatedConfig.contains(reportPath.toString()))
            assertTrue(Files.readString(userConfig) == originalConfig)
            runNode(enabledBridge.configFile, """
                import assert from 'node:assert/strict';
                const config = (await import(process.env.WTR_GENERATED_CONFIG_URL)).default;
                assert.equal(config.coverage, true);
                assert.equal(config.coverageConfig.reportDir, 'project-report');
                assert.deepEqual(config.coverageConfig.reporters, ['text']);
                assert.equal(config.reporters[0].coverageReportPath.endsWith('/coverage/lcov.info'), true);
            """.trimIndent())
        } finally {
            enabledBridge.close()
        }

        val normalBridge = WtrReporterConfigBridge.create(workingDirectory, "", "")
        try {
            assertEquals(null, normalBridge.coverageReportPath)
            assertFalse(normalBridge.coverageExpected)
            runNode(normalBridge.configFile, """
                import assert from 'node:assert/strict';
                const config = (await import(process.env.WTR_GENERATED_CONFIG_URL)).default;
                assert.equal(config.coverage, true);
                assert.equal(config.reporters[0].coverageReportPath, undefined);
            """.trimIndent())
        } finally {
            normalBridge.close()
            deleteDirectory(workingDirectory)
        }
    }

    @Test
    fun `Debug bridge uses the IDE launcher and normal reporting by default`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        val userConfig = workingDirectory.resolve("web-test-runner.config.mjs")
        val originalConfig = "export default { watch: true, browserStartTimeout: Infinity, testsStartTimeout: 321, testsFinishTimeout: 654, reporters: [] };"
        Files.writeString(userConfig, originalConfig)
        val bridge = WtrReporterConfigBridge.create(
            workingDirectory,
            "",
            "",
            watchOverride = false,
            debugMode = true,
        )

        try {
            assertTrue(bridge.ideBrowserLauncherToken != null)
            assertTrue(bridge.ideBrowserLauncherReadyDirectory != null)
            assertTrue(Files.isDirectory(bridge.ideBrowserLauncherReadyDirectory))
            val generatedConfig = Files.readString(bridge.configFile)
            assertTrue(generatedConfig.contains("ide-browser-launcher.mjs"))
            assertFalse(generatedConfig.contains("debug-completion-plugin.mjs"))
            assertTrue(Files.readString(userConfig) == originalConfig)
            runNode(bridge.configFile, """
                import assert from 'node:assert/strict';
                const config = (await import(process.env.WTR_GENERATED_CONFIG_URL)).default;
                assert.equal(config.watch, false);
                assert.equal(config.browsers.length, 1);
                assert.equal(config.browserStartTimeout, 120000);
                assert.ok(Number.isFinite(config.browserStartTimeout));
                assert.equal(config.testsStartTimeout, 321);
                assert.equal(config.testsFinishTimeout, 654);
                assert.ok(config.reporters.length > 0);
                const launcher = config.browsers[0];
                await launcher.initialize(config, ['test/one.test.js']);
                await launcher.initialize(config, ['test/one.test.js', 'test/two.test.js']);
            """.trimIndent())
        } finally {
            bridge.close()
            deleteDirectory(workingDirectory)
        }
    }

    @Test
    fun `IDE browser debug bridge keeps project browser and custom runner HTML restrictions`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        val userConfig = workingDirectory.resolve("web-test-runner.config.mjs")
        Files.writeString(userConfig, "export default { browsers: [{}], testRunnerHtml: 'custom.html', reporters: [] };")
        val bridge = WtrReporterConfigBridge.create(
            workingDirectory,
            "",
            "",
            debugMode = true,
        )

        try {
            val generatedConfig = Files.readString(bridge.configFile)
            assertTrue(generatedConfig.contains("cannot replace configured WTR browsers"))
            assertTrue(generatedConfig.contains("does not support a custom testRunnerHtml"))
        } finally {
            bridge.close()
            deleteDirectory(workingDirectory)
        }
    }

    @Test
    fun `IDE browser debug omits inline groups and preserves top level files`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        val userConfig = workingDirectory.resolve("web-test-runner.config.mjs")
        val originalConfig = """
            export default {
              files: 'test/**/*.test.js',
              groups: [{ name: 'group', files: 'group/**/*.test.js', browsers: ['group-browser'], testRunnerHtml: 'group.html', reporters: [] }],
              reporters: [],
            };
        """.trimIndent()
        Files.writeString(userConfig, originalConfig)
        val bridge = WtrReporterConfigBridge.create(
            workingDirectory,
            "",
            "",
            debugMode = true,
        )

        try {
            assertEquals(originalConfig, Files.readString(userConfig))
            runNode(bridge.configFile, """
                import assert from 'node:assert/strict';
                const config = (await import(process.env.WTR_GENERATED_CONFIG_URL)).default;
                assert.equal(config.groups, undefined);
                assert.equal(config.files, 'test/**/*.test.js');
                assert.equal(config.browsers.length, 1);
                assert.ok(config.reporters.length > 0);
            """.trimIndent())
        } finally {
            bridge.close()
            deleteDirectory(workingDirectory)
        }
    }

    @Test
    fun `IDE browser debug omits external groups and keeps selected files scoped`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        val userConfig = workingDirectory.resolve("web-test-runner.config.mjs")
        val selectedFile = "packages/a/test/one.test.js"
        Files.writeString(
            userConfig,
            "export default { files: 'packages/**/*.test.js', groups: 'groups/*.config.mjs', reporters: [] };",
        )
        val bridge = WtrReporterConfigBridge.create(
            workingDirectory,
            "",
            "",
            filesOverride = listOf(selectedFile),
            debugMode = true,
        )

        try {
            runNode(bridge.configFile, """
                import assert from 'node:assert/strict';
                const config = (await import(process.env.WTR_GENERATED_CONFIG_URL)).default;
                assert.equal(config.groups, undefined);
                assert.deepEqual(config.files, ['packages/a/test/one.test.js']);
                assert.equal(config.browsers.length, 1);
            """.trimIndent())
        } finally {
            bridge.close()
            deleteDirectory(workingDirectory)
        }
    }

    @Test
    fun `rejects group config globs that may override the IDE reporter`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        val userConfig = workingDirectory.resolve("web-test-runner.config.mjs")
        Files.writeString(userConfig, "export default { groups: 'test/*.config.mjs' };")
        val bridge = WtrReporterConfigBridge.create(workingDirectory, "", "")

        try {
            val generatedConfig = Files.readString(bridge.configFile)
            assertTrue(generatedConfig.contains("!Array.isArray(config.groups)"))
            assertTrue(generatedConfig.contains("cannot safely wrap this WTR configuration"))
        } finally {
            bridge.close()
            deleteDirectory(workingDirectory)
        }
    }

    @Test
    fun `retains WTR default reporter when user config does not define reporters`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        Files.writeString(workingDirectory.resolve("web-test-runner.config.mjs"), "export default { files: 'test/*.test.js' };")

        val bridge = WtrReporterConfigBridge.create(workingDirectory, "", "")
        val generatedConfig = Files.readString(bridge.configFile)

        assertTrue(generatedConfig.contains("defaultReporter()"))
        assertTrue(generatedConfig.contains("createRequire"))
        assertTrue(generatedConfig.contains("rootDir: config.rootDir ??"))
        bridge.close()
        deleteDirectory(workingDirectory)
    }

    @Test
    fun `debug bridge warns for known esbuild targets while ordinary runs do not`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        Files.writeString(
            workingDirectory.resolve("web-test-runner.config.mjs"),
            "export default { plugins: [" +
                "{ name: 'esbuild', esbuildConfig: { target: 'auto' } }, " +
                "{ name: 'esbuild', esbuildConfig: { target: ['chrome90', 'es2020'] } }" +
                "], reporters: [] };",
        )

        val debugBridge = WtrReporterConfigBridge.create(workingDirectory, "", "", debugMode = true)
        try {
            assertTrue(Files.readString(debugBridge.configFile).contains("WTR_IDE_DEBUG_WARNING:"))
            runNode(debugBridge.configFile, """
                import assert from 'node:assert/strict';
                const warnings = [];
                const originalWarn = console.warn;
                console.warn = (...values) => warnings.push(values.join(' '));
                const config = (await import(process.env.WTR_GENERATED_CONFIG_URL)).default;
                console.warn = originalWarn;
                assert.equal(warnings.length, 1);
                assert.match(warnings[0], /WTR_IDE_DEBUG_WARNING:/);
                assert.match(warnings[0], /auto/);
                assert.match(warnings[0], /chrome90, es2020/);
                assert.match(warnings[0], /esnext/);
                assert.equal(config.plugins.length, 2);
                assert.equal(config.plugins[1].name, 'esbuild');
            """.trimIndent())
        } finally {
            debugBridge.close()
        }

        val runBridge = WtrReporterConfigBridge.create(workingDirectory, "", "")
        try {
            assertFalse(Files.readString(runBridge.configFile).contains("WTR_IDE_DEBUG_WARNING:"))
            runNode(runBridge.configFile, """
                import assert from 'node:assert/strict';
                const warnings = [];
                const originalWarn = console.warn;
                console.warn = (...values) => warnings.push(values.join(' '));
                await import(process.env.WTR_GENERATED_CONFIG_URL);
                console.warn = originalWarn;
                assert.equal(warnings.length, 0);
            """.trimIndent())
        } finally {
            runBridge.close()
            deleteDirectory(workingDirectory)
        }
    }

    @Test
    fun `debug bridge respects esnext config and both CLI target forms`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        val configFile = workingDirectory.resolve("web-test-runner.config.mjs")
        Files.writeString(configFile, "export default { esbuildTarget: 'auto', plugins: [{ name: 'custom-plugin' }], reporters: [] };")
        val bridge = WtrReporterConfigBridge.create(workingDirectory, "", "", debugMode = true)

        try {
            runNode(bridge.configFile, """
                import assert from 'node:assert/strict';
                const warnings = [];
                const originalWarn = console.warn;
                console.warn = (...values) => warnings.push(values.join(' '));
                await import(process.env.WTR_GENERATED_CONFIG_URL);
                console.warn = originalWarn;
                assert.equal(warnings.length, 0);
            """.trimIndent(), listOf("--esbuild-target=esnext"))

            runNode(bridge.configFile, """
                import assert from 'node:assert/strict';
                const warnings = [];
                const originalWarn = console.warn;
                console.warn = (...values) => warnings.push(values.join(' '));
                await import(process.env.WTR_GENERATED_CONFIG_URL);
                console.warn = originalWarn;
                assert.equal(warnings.length, 1);
                assert.match(warnings[0], /--esbuild-target: chrome90/);
            """.trimIndent(), listOf("--esbuild-target", "chrome90"))

            Files.writeString(configFile, "export default { esbuildTarget: 'esnext', plugins: [{ name: 'custom-plugin' }], reporters: [] };")
            runNode(bridge.configFile, """
                import assert from 'node:assert/strict';
                const warnings = [];
                const originalWarn = console.warn;
                console.warn = (...values) => warnings.push(values.join(' '));
                await import(process.env.WTR_GENERATED_CONFIG_URL);
                console.warn = originalWarn;
                assert.equal(warnings.length, 0);
            """.trimIndent())
        } finally {
            bridge.close()
            deleteDirectory(workingDirectory)
        }
    }

    @Test
    fun `debug bridge ignores missing esbuild target and unrelated plugins`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        Files.writeString(
            workingDirectory.resolve("web-test-runner.config.mjs"),
            "export default { plugins: [{ name: 'custom-plugin', esbuildConfig: { target: 'auto' } }, { name: 'esbuild' }, { name: 'esbuild', esbuildConfig: { target: 'esnext' } }], reporters: [] };",
        )
        val bridge = WtrReporterConfigBridge.create(workingDirectory, "", "", debugMode = true)

        try {
            runNode(bridge.configFile, """
                import assert from 'node:assert/strict';
                const warnings = [];
                const originalWarn = console.warn;
                console.warn = (...values) => warnings.push(values.join(' '));
                await import(process.env.WTR_GENERATED_CONFIG_URL);
                console.warn = originalWarn;
                assert.equal(warnings.length, 0);
            """.trimIndent())
        } finally {
            bridge.close()
            deleteDirectory(workingDirectory)
        }
    }

    @Test
    fun `Debug bridge preserves configured plugins without the manual completion bridge`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        Files.writeString(
            workingDirectory.resolve("web-test-runner.config.mjs"),
            "export default { plugins: [{ name: 'custom-plugin' }], reporters: [] };",
        )
        val debugBridge = WtrReporterConfigBridge.create(workingDirectory, "", "", debugMode = true)
        val runBridge = WtrReporterConfigBridge.create(workingDirectory, "", "")

        try {
            runNode(debugBridge.configFile, """
                import assert from 'node:assert/strict';
                const config = (await import(process.env.WTR_GENERATED_CONFIG_URL)).default;
                assert.equal(config.plugins.length, 1);
                assert.equal(config.plugins[0].name, 'custom-plugin');
                assert.equal(config.browsers.length, 1);
            """.trimIndent())
            assertFalse(Files.readString(runBridge.configFile).contains("debug-completion-plugin.mjs"))
            assertFalse(Files.readString(debugBridge.configFile).contains("debug-completion-plugin.mjs"))
        } finally {
            debugBridge.close()
            runBridge.close()
            deleteDirectory(workingDirectory)
        }
    }

    @Test
    fun `rejects config overrides hidden in additional arguments`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")

        val error = try {
            WtrReporterConfigBridge.create(workingDirectory, "", "--config custom.config.mjs")
            throw AssertionError("Expected additional config flag to be rejected")
        } catch (exception: IllegalArgumentException) {
            exception
        }

        assertTrue(error.message.orEmpty().contains("dedicated WTR config field"))
        deleteDirectory(workingDirectory)
    }

    @Test
    fun `failed test config pins selected files and keeps root safety checks`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        Files.writeString(workingDirectory.resolve("web-test-runner.config.mjs"), "export default { files: 'test/**/*.js' };")

        val bridge = WtrReporterConfigBridge.create(
            workingDirectory,
            "",
            "",
            listOf("test/failing.test.js"),
            false,
        )
        val generatedConfig = Files.readString(bridge.configFile)

        assertTrue(generatedConfig.contains("const selectedFiles = [\"test/failing.test.js\"]"))
        assertTrue(generatedConfig.contains("updateSnapshots: false"))
        assertTrue(generatedConfig.contains("scopedGroups"))
        assertTrue(generatedConfig.contains("const effectiveRootDir"))
        bridge.close()
        deleteDirectory(workingDirectory)
    }

    @Test
    fun `file-scoped config narrows matching groups and preserves configured default group`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        val firstFile = "packages/a/test/one.test.js"
        val secondFile = "packages/b/test/two.test.js"
        val excludedFile = "packages/a/test/excluded.test.js"
        listOf(firstFile, secondFile, excludedFile).forEach { file ->
            val path = workingDirectory.resolve(file)
            Files.createDirectories(path.parent)
            Files.writeString(path, "")
        }
        Files.writeString(
            workingDirectory.resolve("web-test-runner.config.mjs"),
            """
                export default {
                  rootDir: '.',
                  files: 'packages/a/test/**/*.test.js',
                  groups: [
                    { name: 'a', files: ['packages/a/test/**/*.test.js', '!packages/a/test/excluded.test.js'], browsers: ['a'], testRunnerHtml: 'a.html' },
                    { name: 'b', files: 'packages/b/test/**/*.test.js', browsers: ['b'] },
                    { name: 'overlapping', files: 'packages/*/test/**/*.test.js', testRunnerHtml: 'shared.html' },
                    { name: 'unmatched', files: 'packages/c/test/**/*.test.js' },
                  ],
                  reporters: [],
                };
            """.trimIndent(),
        )
        installGlobbyForTest(workingDirectory)

        val bridge = WtrReporterConfigBridge.create(
            workingDirectory,
            "",
            "",
            listOf(firstFile, secondFile, excludedFile),
            false,
        )

        try {
            runNode(bridge.configFile, """
                import assert from 'node:assert/strict';
                const config = (await import(process.env.WTR_GENERATED_CONFIG_URL)).default;
                assert.equal(config.rootDir, '.');
                assert.deepEqual(config.files, ['packages/a/test/one.test.js', 'packages/a/test/excluded.test.js']);
                assert.deepEqual(config.groups.map(group => group.name), ['a', 'b', 'overlapping']);
                assert.deepEqual(config.groups[0].files, ['packages/a/test/one.test.js']);
                assert.deepEqual(config.groups[0].browsers, ['a']);
                assert.equal(config.groups[0].testRunnerHtml, 'a.html');
                assert.deepEqual(config.groups[1].files, ['packages/b/test/two.test.js']);
                assert.deepEqual(config.groups[2].files, [
                  'packages/a/test/one.test.js',
                  'packages/b/test/two.test.js',
                  'packages/a/test/excluded.test.js',
                ]);
                assert.equal(config.groups[2].testRunnerHtml, 'shared.html');
            """.trimIndent())
        } finally {
            bridge.close()
            deleteDirectory(workingDirectory)
        }
    }

    @Test
    fun `file-scoped groups do not create a default group when config has no top-level files`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        val selectedFile = "packages/a/test/one.test.js"
        val path = workingDirectory.resolve(selectedFile)
        Files.createDirectories(path.parent)
        Files.writeString(path, "")
        Files.writeString(
            workingDirectory.resolve("web-test-runner.config.mjs"),
            "export default { groups: [{ name: 'a', files: 'packages/a/test/**/*.test.js' }], reporters: [] };",
        )
        installGlobbyForTest(workingDirectory)

        val bridge = WtrReporterConfigBridge.create(workingDirectory, "", "", listOf(selectedFile), false)

        try {
            runNode(bridge.configFile, """
                import assert from 'node:assert/strict';
                const config = (await import(process.env.WTR_GENERATED_CONFIG_URL)).default;
                assert.equal(config.files, undefined);
                assert.deepEqual(config.groups.map(group => group.name), ['a']);
                assert.deepEqual(config.groups[0].files, ['packages/a/test/one.test.js']);
            """.trimIndent())
        } finally {
            bridge.close()
            deleteDirectory(workingDirectory)
        }
    }

    @Test
    fun `file-scoped group config rejects selections with no matching group`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        val selectedFile = "packages/a/test/one.test.js"
        val path = workingDirectory.resolve(selectedFile)
        Files.createDirectories(path.parent)
        Files.writeString(path, "")
        Files.writeString(
            workingDirectory.resolve("web-test-runner.config.mjs"),
            "export default { groups: [{ name: 'b', files: 'packages/b/test/**/*.test.js' }], reporters: [] };",
        )
        installGlobbyForTest(workingDirectory)

        val bridge = WtrReporterConfigBridge.create(workingDirectory, "", "", listOf(selectedFile), false)

        try {
            runNode(bridge.configFile, """
                import assert from 'node:assert/strict';
                await assert.rejects(
                  import(process.env.WTR_GENERATED_CONFIG_URL),
                  /The file-scoped WTR run cannot safely narrow this configuration/,
                );
            """.trimIndent())
        } finally {
            bridge.close()
            deleteDirectory(workingDirectory)
        }
    }

    @Test
    fun `file-scoped groups reject a root directory outside the run working directory`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        val selectedFile = "packages/a/test/one.test.js"
        val path = workingDirectory.resolve(selectedFile)
        Files.createDirectories(path.parent)
        Files.writeString(path, "")
        Files.writeString(
            workingDirectory.resolve("web-test-runner.config.mjs"),
            "export default { rootDir: '..', groups: [{ name: 'a', files: 'packages/a/test/**/*.test.js' }], reporters: [] };",
        )
        installGlobbyForTest(workingDirectory)

        val bridge = WtrReporterConfigBridge.create(workingDirectory, "", "", listOf(selectedFile), false)

        try {
            runNode(bridge.configFile, """
                import assert from 'node:assert/strict';
                await assert.rejects(
                  import(process.env.WTR_GENERATED_CONFIG_URL),
                  /The file-scoped WTR run cannot safely narrow this configuration/,
                );
            """.trimIndent())
        } finally {
            bridge.close()
            deleteDirectory(workingDirectory)
        }
    }

    @Test
    fun `gutter config pins one file without adding a test title filter`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        val userConfig = workingDirectory.resolve("web-test-runner.config.mjs")
        val originalConfig = "export default { testFramework: { config: { timeout: 1000 } } };"
        Files.writeString(userConfig, originalConfig)

        val bridge = WtrReporterConfigBridge.create(
            workingDirectory,
            "",
            "",
            listOf("test/example.test.js"),
            false,
        )
        val generatedConfig = Files.readString(bridge.configFile)

        assertTrue(generatedConfig.contains("const selectedFiles = [\"test/example.test.js\"]"))
        assertTrue(generatedConfig.contains("config.groups !== undefined"))
        assertFalse(generatedConfig.contains("applyMochaScope"))
        assertFalse(generatedConfig.contains("grep"))
        assertTrue(Files.readString(userConfig) == originalConfig)

        bridge.close()
        deleteDirectory(workingDirectory)
    }

    @Test
    fun `gutter config preserves WTR plugins and framework configuration`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        Files.writeString(
            workingDirectory.resolve("web-test-runner.config.mjs"),
            "export default { plugins: [{ name: 'custom-plugin' }], testFramework: { config: { timeout: 1000 } }, reporters: [] };",
        )
        val bridge = WtrReporterConfigBridge.create(
            workingDirectory,
            "",
            "",
            listOf("test/example.test.js"),
            false,
        )

        try {
            runNode(bridge.configFile, """
                import assert from 'node:assert/strict';
                const config = (await import(process.env.WTR_GENERATED_CONFIG_URL)).default;
                assert.deepEqual(config.plugins, [{ name: 'custom-plugin' }]);
                assert.deepEqual(config.files, ['test/example.test.js']);
                assert.deepEqual(config.testFramework, { config: { timeout: 1000 } });
            """.trimIndent())
        } finally {
            bridge.close()
            deleteDirectory(workingDirectory)
        }
    }

    @Test
    fun `gutter config preserves custom test runner HTML`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        Files.writeString(
            workingDirectory.resolve("web-test-runner.config.mjs"),
            "export default { testRunnerHtml: 'custom.html', reporters: [] };",
        )
        val bridge = WtrReporterConfigBridge.create(
            workingDirectory,
            "",
            "",
            listOf("test/example.test.js"),
            false,
        )

        try {
            runNode(bridge.configFile, """
                import assert from 'node:assert/strict';
                const config = (await import(process.env.WTR_GENERATED_CONFIG_URL)).default;
                assert.equal(config.testRunnerHtml, 'custom.html');
                assert.deepEqual(config.files, ['test/example.test.js']);
            """.trimIndent())
        } finally {
            bridge.close()
            deleteDirectory(workingDirectory)
        }
    }

    @Test
    fun `debug config adds an identity source map for the selected JavaScript file`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        val testFile = workingDirectory.resolve("test/example.test.js")
        val source = "const answer = 42;\nconsole.log(answer);\n"
        Files.createDirectories(testFile.parent)
        Files.writeString(testFile, source)
        Files.writeString(
            workingDirectory.resolve("web-test-runner.config.mjs"),
            "export default { plugins: [{ name: 'custom-plugin' }], reporters: [] };",
        )
        val bridge = WtrReporterConfigBridge.create(
            workingDirectory,
            "",
            "",
            listOf("test/example.test.js"),
            false,
            debugMode = true,
        )

        try {
            runNode(bridge.configFile, """
                import assert from 'node:assert/strict';
                import path from 'node:path';
                import { pathToFileURL } from 'node:url';

                const config = (await import(process.env.WTR_GENERATED_CONFIG_URL)).default;
                assert.equal(config.plugins[0].name, 'custom-plugin');
                const sourceMapPlugin = config.plugins[1];
                assert.equal(sourceMapPlugin.name, 'wtr-ide-original-source');
                const source = 'const answer = 42;\nconsole.log(answer);\n';
                const transformed = await sourceMapPlugin.transform({ path: '/test/example.test.js', body: source });
                const sourceMapBase64 = transformed.body.match(/sourceMappingURL=data:application\/json;base64,([A-Za-z0-9+/=]+)/)?.[1];
                assert.ok(sourceMapBase64);
                const sourceMap = JSON.parse(Buffer.from(sourceMapBase64, 'base64').toString('utf8'));
                assert.equal(sourceMap.sources[0], pathToFileURL(path.resolve(config.rootDir, config.files[0])).href);
                assert.equal(sourceMap.sourcesContent[0], source);
                assert.equal(sourceMap.mappings, 'AAAA;AACA');
                assert.equal(
                  await sourceMapPlugin.transform({ path: '/test/other.test.js', body: source }),
                  undefined,
                );
            """.trimIndent())
        } finally {
            bridge.close()
            deleteDirectory(workingDirectory)
        }
    }

    private fun runNode(configFile: Path, script: String, arguments: List<String> = emptyList()) {
        val command = buildList {
            addAll(listOf("node", "--input-type=module", "--eval", script))
            if (arguments.isNotEmpty()) {
                add("--")
                addAll(arguments)
            }
        }
        val process = ProcessBuilder(command)
            .redirectErrorStream(true)
            .apply { environment()["WTR_GENERATED_CONFIG_URL"] = configFile.toUri().toASCIIString() }
            .start()
        val completed = process.waitFor(20, TimeUnit.SECONDS)
        if (!completed) process.destroyForcibly()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        assertTrue("Node config check timed out: $output", completed)
        assertTrue("Node config check failed: $output", process.exitValue() == 0)
    }

    private fun installGlobbyForTest(workingDirectory: Path) {
        val runnerDirectory = workingDirectory.resolve("node_modules/@web/test-runner")
        val runnerEntry = runnerDirectory.resolve("index.cjs")
        val coreDirectory = runnerDirectory.resolve("node_modules/@web/test-runner-core")
        val coreEntry = coreDirectory.resolve("index.cjs")
        val globbyEntry = coreDirectory.resolve("node_modules/globby/index.js")
        Files.createDirectories(globbyEntry.parent)
        Files.writeString(runnerDirectory.resolve("package.json"), """{"main":"index.cjs"}""")
        Files.writeString(runnerEntry, "")
        Files.writeString(coreDirectory.resolve("package.json"), """{"main":"index.cjs"}""")
        Files.writeString(coreEntry, "")
        Files.writeString(globbyEntry, """
            const { glob } = require('node:fs/promises');
            module.exports = async (patterns, { cwd }) => {
              const includes = patterns.filter(pattern => !pattern.startsWith('!'));
              const excludes = patterns.filter(pattern => pattern.startsWith('!')).map(pattern => pattern.slice(1));
              const files = new Set();
              for (const pattern of includes) {
                for await (const file of glob(pattern, { cwd })) files.add(file.replaceAll(String.fromCharCode(92), '/'));
              }
              for (const pattern of excludes) {
                for await (const file of glob(pattern, { cwd })) files.delete(file.replaceAll(String.fromCharCode(92), '/'));
              }
              return [...files];
            };
        """.trimIndent())
    }

    private fun deleteDirectory(directory: Path) {
        Files.walk(directory).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
        }
    }
}