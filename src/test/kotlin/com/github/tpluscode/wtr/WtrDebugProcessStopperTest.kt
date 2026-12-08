package com.github.tpluscode.wtr

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.OSProcessHandler
import com.intellij.xdebugger.XDebugSession
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WtrDebugProcessStopperTest {
    @Test
    fun `automatic completion stops WTR before closing debugger sessions`() {
        val actions = mutableListOf<String>()

        stopWtrDebugRunAfterCompletion(
            stopWtrProcess = { actions += "wtr" },
            closeDebugSessions = { actions += "debuggers" },
        )

        assertEquals(listOf("wtr", "debuggers"), actions)
    }

    @Test
    fun `stops the IDE debug session and destroys its process handler`() {
        val processHandler = OSProcessHandler(
            GeneralCommandLine("node").withParameters("-e", "setInterval(() => {}, 1000)"),
        )
        val debugSessionStopped = AtomicBoolean(false)
        val debugSession = Proxy.newProxyInstance(
            XDebugSession::class.java.classLoader,
            arrayOf(XDebugSession::class.java),
        ) { _, method, _ ->
            if (method.name == "stop") debugSessionStopped.set(true)
            null
        } as XDebugSession
        val browserPageClosed = AtomicBoolean(false)
        val runContentRemoved = AtomicBoolean(false)

        try {
            processHandler.startNotify()
            stopWtrDebugProcess(
                processHandler,
                debugSession,
                closeBrowserPage = { onClosed ->
                    browserPageClosed.set(true)
                    onClosed()
                },
                closeRunContent = { runContentRemoved.set(true) },
            )

            assertTrue("The owned Chrome page should be closed.", browserPageClosed.get())
            assertTrue("The IDE debugger session should be stopped.", debugSessionStopped.get())
            assertTrue("The process handler should be destroyed as a fallback.", processHandler.waitFor(5_000))
            assertTrue("The IDE debugger tab should be removed.", runContentRemoved.get())
        } finally {
            if (!processHandler.isProcessTerminated) {
                processHandler.destroyProcess()
                processHandler.waitFor(5_000)
            }
        }
    }

    @Test
    fun `waits for the owned browser page close request before stopping the debugger`() {
        val processHandler = OSProcessHandler(
            GeneralCommandLine("node").withParameters("-e", "setInterval(() => {}, 1000)"),
        )
        val actions = mutableListOf<String>()
        var completeBrowserClose: (() -> Unit)? = null
        val debugSession = Proxy.newProxyInstance(
            XDebugSession::class.java.classLoader,
            arrayOf(XDebugSession::class.java),
        ) { _, method, _ ->
            if (method.name == "stop") actions += "debugger-stop"
            null
        } as XDebugSession

        try {
            processHandler.startNotify()
            stopWtrDebugProcess(
                processHandler,
                debugSession,
                closeBrowserPage = { onClosed ->
                    actions += "browser-close-request"
                    completeBrowserClose = onClosed
                },
                closeRunContent = { actions += "content-removed" },
            )

            assertEquals(listOf("browser-close-request"), actions)
            completeBrowserClose?.invoke()
            completeBrowserClose?.invoke()

            assertEquals(listOf("browser-close-request", "debugger-stop", "content-removed"), actions)
            assertTrue(processHandler.waitFor(5_000))
        } finally {
            if (!processHandler.isProcessTerminated) {
                processHandler.destroyProcess()
                processHandler.waitFor(5_000)
            }
        }
    }
}