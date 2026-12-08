package com.github.tpluscode.wtr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WtrDebugSessionLifecycleTest {
    private val lifecycle = WtrDebugSessionLifecycle<Any, Any, String>()

    @Test
    fun `serializes debugger targets until each startup callback`() {
        lifecycle.enqueueTargets(listOf("first", "second"))
        val firstConfiguration = Any()
        val secondConfiguration = Any()
        val firstProcess = Any()
        val secondProcess = Any()

        assertEquals("first", lifecycle.nextTarget())
        assertNull(lifecycle.nextTarget())
        assertTrue(lifecycle.registerConfiguration(firstConfiguration))
        assertTrue(lifecycle.processStarted(firstConfiguration, firstProcess).shouldLaunchNext)

        assertEquals("second", lifecycle.nextTarget())
        assertTrue(lifecycle.registerConfiguration(secondConfiguration))
        assertTrue(lifecycle.processStarted(secondConfiguration, secondProcess).shouldLaunchNext)
        assertNull(lifecycle.nextTarget())

        assertEquals(setOf(firstProcess, secondProcess), lifecycle.dispose()?.toSet())
        assertNull(lifecycle.dispose())
        assertFalse(lifecycle.ownsConfiguration(firstConfiguration))
    }

    @Test
    fun `continues after a startup failure and ignores unrelated callbacks`() {
        lifecycle.enqueueTargets(listOf("first", "second"))
        val configuration = Any()
        val unrelatedConfiguration = Any()
        val secondConfiguration = Any()
        val process = Any()

        assertEquals("first", lifecycle.nextTarget())
        assertTrue(lifecycle.registerConfiguration(configuration))
        assertFalse(lifecycle.failedToStart(unrelatedConfiguration).shouldLaunchNext)
        assertFalse(lifecycle.processStarted(unrelatedConfiguration, Any()).accepted)
        assertNull(lifecycle.nextTarget())

        val failure = lifecycle.failedToStart(configuration)

        assertTrue(failure.shouldLaunchNext)
        assertTrue(failure.processes.isEmpty())
        assertEquals("second", lifecycle.nextTarget())
        assertTrue(lifecycle.registerConfiguration(secondConfiguration))
        assertTrue(lifecycle.processStarted(secondConfiguration, process).accepted)
    }

    @Test
    fun `synchronous launch failure releases the next target`() {
        lifecycle.enqueueTargets(listOf("first", "second"))

        assertEquals("first", lifecycle.nextTarget())
        assertTrue(lifecycle.launchFailedBeforeConfiguration())
        assertEquals("second", lifecycle.nextTarget())
    }

    @Test
    fun `discards queued targets and rejects a late process start after disposal`() {
        lifecycle.enqueueTargets(listOf("first", "second"))
        val configuration = Any()

        assertEquals("first", lifecycle.nextTarget())
        assertTrue(lifecycle.registerConfiguration(configuration))
        assertTrue(lifecycle.dispose()?.isEmpty() == true)

        assertNull(lifecycle.nextTarget())
        assertFalse(lifecycle.processStarted(configuration, Any()).accepted)
        assertTrue(lifecycle.isSettled)
    }


    @Test
    fun `removes a terminated process without affecting other sessions`() {
        lifecycle.enqueueTargets(listOf("first", "second"))
        val firstConfiguration = Any()
        val secondConfiguration = Any()
        val firstProcess = Any()
        val secondProcess = Any()

        assertEquals("first", lifecycle.nextTarget())
        assertTrue(lifecycle.registerConfiguration(firstConfiguration))
        assertTrue(lifecycle.processStarted(firstConfiguration, firstProcess).shouldLaunchNext)
        assertEquals("second", lifecycle.nextTarget())
        assertTrue(lifecycle.registerConfiguration(secondConfiguration))
        assertTrue(lifecycle.processStarted(secondConfiguration, secondProcess).shouldLaunchNext)

        lifecycle.processTerminated(firstConfiguration, firstProcess)

        assertEquals(listOf(secondProcess), lifecycle.dispose())
    }

    @Test
    fun `removes a process when its WTR session stop event arrives`() {
        lifecycle.enqueueTargets(listOf("first", "second"))
        val firstConfiguration = Any()
        val secondConfiguration = Any()
        val firstProcess = Any()
        val secondProcess = Any()
        assertEquals("first", lifecycle.nextTarget())
        lifecycle.registerConfiguration(firstConfiguration)
        lifecycle.processStarted(firstConfiguration, firstProcess)
        assertEquals("second", lifecycle.nextTarget())
        lifecycle.registerConfiguration(secondConfiguration)
        lifecycle.processStarted(secondConfiguration, secondProcess)

        assertTrue(lifecycle.processStopping(firstProcess))
        assertFalse(lifecycle.processStopping(firstProcess))
        assertEquals(listOf(secondProcess), lifecycle.dispose())
    }

    @Test
    fun `failed startup removes only its pending configuration and preserves active sessions`() {
        val activeConfiguration = Any()
        val activeProcess = Any()
        lifecycle.enqueueTargets(listOf("first", "second"))
        assertEquals("first", lifecycle.nextTarget())
        assertTrue(lifecycle.registerConfiguration(activeConfiguration))
        assertTrue(lifecycle.processStarted(activeConfiguration, activeProcess).shouldLaunchNext)

        val failedConfiguration = Any()
        assertEquals("second", lifecycle.nextTarget())
        assertTrue(lifecycle.registerConfiguration(failedConfiguration))

        assertTrue(lifecycle.failedToStart(failedConfiguration).processes.isEmpty())
        assertFalse(lifecycle.ownsConfiguration(failedConfiguration))
        assertTrue(lifecycle.ownsConfiguration(activeConfiguration))
        assertEquals(listOf(activeProcess), lifecycle.dispose())
    }

    @Test
    fun `rejects queued targets and late process starts after disposal`() {
        lifecycle.enqueueTargets(listOf("first"))
        assertEquals("first", lifecycle.nextTarget())
        val configuration = Any()
        assertTrue(lifecycle.registerConfiguration(configuration))
        lifecycle.dispose()

        assertTrue(lifecycle.isDisposed)
        assertFalse(lifecycle.registerConfiguration(Any()))
        assertFalse(lifecycle.processStarted(configuration, Any()).accepted)
        assertTrue(lifecycle.isSettled)
    }

    @Test
    fun `failed callback after disposal settles its pending configuration`() {
        lifecycle.enqueueTargets(listOf("first"))
        assertEquals("first", lifecycle.nextTarget())
        val configuration = Any()
        assertTrue(lifecycle.registerConfiguration(configuration))
        lifecycle.dispose()

        assertFalse(lifecycle.isSettled)
        assertTrue(lifecycle.ownsConfiguration(configuration))

        assertTrue(lifecycle.failedToStart(configuration).processes.isEmpty())
        assertTrue(lifecycle.isSettled)
    }

    @Test
    fun `debug and run use the test tree console`() {
        assertEquals(WtrConsoleMode.DEBUG_TEST_TREE, wtrConsoleMode(WTR_DEBUG_EXECUTOR_ID))
        assertEquals(WtrConsoleMode.RUN_TEST_TREE, wtrConsoleMode("Run"))
    }

}