package com.github.tpluscode.wtr

import com.intellij.javascript.debugger.execution.JavaScriptDebugConfiguration
import com.intellij.javascript.debugger.execution.JavascriptDebugConfigurationType
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import java.nio.file.Path

class WtrIdeBrowserDebugConfigurationTest : BasePlatformTestCase() {
    fun testConfigurationIdentityIsUniquePerWtrSessionAndRun() {
        val factory = JavascriptDebugConfigurationType.getTypeInstance().configurationFactories.first()
        fun configuration(token: String, sessionId: String) = JavaScriptDebugConfiguration(
            project,
            factory,
            wtrIdeBrowserDebugConfigurationName(token, sessionId),
        )

        val firstSession = configuration("run-token-one", "session-one")
        val repeatedSession = configuration("run-token-one", "session-one")
        val secondSession = configuration("run-token-one", "session-two")
        val nextRun = configuration("run-token-two", "session-one")

        assertEquals(firstSession.name, repeatedSession.name)
        assertNotEquals(firstSession.name, secondSession.name)
        assertNotEquals(firstSession.name, nextRun.name)
        assertTrue(firstSession.name.matches(Regex("WTR Browser Debug [A-Za-z0-9_-]+")))
        assertTrue(firstSession.name.length <= 100)
    }

    fun testSourceMappingsAreAppliedToTheJavaScriptDebugConfiguration() {
        val factory = JavascriptDebugConfigurationType.getTypeInstance().configurationFactories.first()
        val configuration = JavaScriptDebugConfiguration(project, factory, "WTR source mapping")
        val sourceRoot = Path.of("/Users/tplus/projects/zazuko/rdfjs-elements")
        val sourceFile = sourceRoot.resolve("packages/lit-helpers/test/localizedLiteral.test.js")

        applyWtrIdeBrowserSourceMappings(
            configuration,
            "http://localhost:8000/?wtr-session-id=one",
            sourceRoot,
            listOf(sourceFile),
        )

        assertEquals(4, configuration.mappings.size)
        assertEquals(
            sourceFile.toString(),
            configuration.mappings[0].localFilePath,
        )
        assertEquals(
            "http://localhost:8000/packages/lit-helpers/test/localizedLiteral.test.js?wtr-session-id=one",
            configuration.mappings[0].remoteUrl,
        )
        assertEquals(sourceFile.toString(), configuration.mappings[1].localFilePath)
        assertEquals(
            "http://localhost:8000/packages/lit-helpers/test/localizedLiteral.test.js",
            configuration.mappings[1].remoteUrl,
        )
        assertEquals("http://localhost:8000/packages/lit-helpers/test", configuration.mappings[2].remoteUrl)
        assertEquals("http://localhost:8000", configuration.mappings[3].remoteUrl)
    }

    fun testSelectedFilesOutsideTheWtrRootAreNotMapped() {
        val mappings = wtrIdeBrowserSourceMappings(
            "http://localhost:8000/?wtr-session-id=one",
            Path.of("/project"),
            listOf(Path.of("/other-project/test.js")),
        )

        assertEquals(1, mappings.size)
        assertEquals("/project", mappings.single().localFilePath)
        assertEquals("http://localhost:8000", mappings.single().remoteUrl)
    }

    fun testSourceMappingsPreferTheSessionSourceFileAndRetainDirectoryFallbacks() {
        val mappings = wtrIdeBrowserSourceMappings(
            "http://localhost:8000/packages/lit-helpers/test/localizedLiteral.test.js?wtr-session-id=one#debug",
            Path.of("/Users/tplus/projects/zazuko/rdfjs-elements/../rdfjs-elements"),
        )

        assertEquals(3, mappings.size)
        assertEquals(
            "/Users/tplus/projects/zazuko/rdfjs-elements/packages/lit-helpers/test/localizedLiteral.test.js",
            mappings[0].localFilePath,
        )
        assertEquals(
            "http://localhost:8000/packages/lit-helpers/test/localizedLiteral.test.js",
            mappings[0].remoteUrl,
        )
        assertEquals("/Users/tplus/projects/zazuko/rdfjs-elements/packages/lit-helpers/test", mappings[1].localFilePath)
        assertEquals("http://localhost:8000/packages/lit-helpers/test", mappings[1].remoteUrl)
        assertEquals("/Users/tplus/projects/zazuko/rdfjs-elements", mappings[2].localFilePath)
        assertEquals("http://localhost:8000", mappings[2].remoteUrl)
    }
}