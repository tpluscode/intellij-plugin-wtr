package com.github.tpluscode.wtr

import com.intellij.javascript.debugger.execution.JavaScriptDebugConfiguration
import com.intellij.javascript.debugger.execution.JavascriptDebugConfigurationType
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue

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
}