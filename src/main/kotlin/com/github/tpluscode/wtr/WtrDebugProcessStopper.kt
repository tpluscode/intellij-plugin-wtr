package com.github.tpluscode.wtr

import com.intellij.execution.process.ProcessHandler
import com.intellij.xdebugger.XDebugSession
import java.util.concurrent.atomic.AtomicBoolean

internal fun stopWtrDebugRunAfterCompletion(
    stopWtrProcess: () -> Unit,
    closeDebugSessions: () -> Unit,
) {
    try {
        stopWtrProcess()
    } finally {
        closeDebugSessions()
    }
}

internal fun stopWtrDebugProcess(
    processHandler: ProcessHandler,
    debugSession: XDebugSession?,
    closeBrowserPage: (onClosed: () -> Unit) -> Unit = { it() },
    closeRunContent: () -> Unit,
) {
    val finished = AtomicBoolean(false)
    val finish = {
        if (finished.compareAndSet(false, true)) {
            try {
                debugSession?.stop()
            } finally {
                try {
                    if (!processHandler.isProcessTerminated) processHandler.destroyProcess()
                } finally {
                    closeRunContent()
                }
            }
        }
    }

    try {
        closeBrowserPage(finish)
    } catch (_: Exception) {
        finish()
    }
}