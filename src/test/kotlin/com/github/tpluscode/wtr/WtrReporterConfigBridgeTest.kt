package com.github.tpluscode.wtr

import java.nio.file.Files
import java.nio.file.Path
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
        assertTrue(generatedConfig.contains("...config, reporters"))
        assertTrue(Files.exists(bridge.configFile))
        assertTrue(Files.readString(userConfig) == originalConfig)

        bridge.close()

        assertFalse(Files.exists(bridge.configFile))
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

    private fun deleteDirectory(directory: Path) {
        Files.walk(directory).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
        }
    }
}