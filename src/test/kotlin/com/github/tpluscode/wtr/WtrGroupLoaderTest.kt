package com.github.tpluscode.wtr

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WtrGroupLoaderTest {
    @Rule
    @JvmField
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `loads default and named groups from the selected JavaScript config`() {
        val workingDirectory = temporaryFolder.newFolder("project").toPath()
        val config = workingDirectory.resolve("web-test-runner.config.mjs")
        Files.writeString(
            config,
            "export default { files: 'test/**/*.test.js', groups: [{ name: 'unit' }, { name: 'browser' }] };",
        )

        val groups = WtrGroupLoader.load("node", workingDirectory, config, "", null)

        assertEquals(listOf("default", "unit", "browser"), groups)
    }

    @Test
    fun `returns no choices when configuration is absent`() {
        val workingDirectory = temporaryFolder.newFolder("project").toPath()

        assertEquals(emptyList<String>(), WtrGroupLoader.load("node", workingDirectory, null, "", null))
    }

    @Test
    fun `reports invalid config exports rather than replacing selected group`() {
        val workingDirectory = temporaryFolder.newFolder("project").toPath()
        val config = workingDirectory.resolve("web-test-runner.config.mjs")
        Files.writeString(config, "export default () => ({ groups: [{ name: 'dynamic' }] });")

        val exception = assertThrows(IllegalArgumentException::class.java) {
            WtrGroupLoader.load("node", workingDirectory, config, "", null)
        }

        assertTrue(exception.message.orEmpty().contains("default-exported object"))
    }
}