package com.github.tpluscode.wtr

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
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
        assertTrue(generatedConfig.contains("reporters.push(createTeamCityReporter())"))
        assertTrue(generatedConfig.contains("...config, watch: false, reporters"))
        assertTrue(Files.exists(bridge.configFile))
        assertTrue(Files.readString(userConfig) == originalConfig)

        bridge.close()

        assertFalse(Files.exists(bridge.configFile))
        deleteDirectory(workingDirectory)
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
    fun `rejects group config globs that may override the IDE reporter`() {
        val workingDirectory = Files.createTempDirectory("wtr-config-test-")
        val userConfig = workingDirectory.resolve("web-test-runner.config.mjs")
        Files.writeString(userConfig, "export default { groups: 'test/*.config.mjs' };")
        val bridge = WtrReporterConfigBridge.create(workingDirectory, "", "")

        try {
            val generatedConfig = Files.readString(bridge.configFile)
            assertTrue(generatedConfig.contains("typeof config.groups === 'string'"))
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
    fun `failed test config pins selected files and rejects configured groups or a different root`() {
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

        assertTrue(generatedConfig.contains("files: [\"test/failing.test.js\"]"))
        assertTrue(generatedConfig.contains("updateSnapshots: false"))
        assertTrue(generatedConfig.contains("config.groups !== undefined"))
        assertTrue(generatedConfig.contains("path.resolve(config.rootDir)"))
        bridge.close()
        deleteDirectory(workingDirectory)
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

        assertTrue(generatedConfig.contains("files: [\"test/example.test.js\"]"))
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

    private fun runNode(configFile: Path, script: String) {
        val process = ProcessBuilder("node", "--input-type=module", "--eval", script)
            .redirectErrorStream(true)
            .apply { environment()["WTR_GENERATED_CONFIG_URL"] = configFile.toUri().toASCIIString() }
            .start()
        val completed = process.waitFor(20, TimeUnit.SECONDS)
        if (!completed) process.destroyForcibly()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        assertTrue("Node config check timed out: $output", completed)
        assertTrue("Node config check failed: $output", process.exitValue() == 0)
    }

    private fun deleteDirectory(directory: Path) {
        Files.walk(directory).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
        }
    }
}