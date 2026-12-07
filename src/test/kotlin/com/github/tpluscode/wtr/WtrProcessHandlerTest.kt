package com.github.tpluscode.wtr

import com.intellij.execution.process.OSProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.openapi.util.Key
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class WtrProcessHandlerTest : BasePlatformTestCase() {
    fun testWatchProcessHasTtyAndPreservesTeamCityOutput() {
        val (exitCode, output) = runNode(
            watchEnabled = true,
            script = """
                process.stdout.write('TTY:' + [process.stdin.isTTY, process.stdout.isTTY, process.stderr.isTTY].map(Boolean).join(':') + '\n');
                process.stdout.write("##teamcity[testStarted name='watch sample']\n");
            """.trimIndent(),
        )

        assertEquals(0, exitCode)
        assertTrue(output, output.contains("TTY:true:true:true"))
        assertTrue(output, output.contains("##teamcity[testStarted name='watch sample']"))
    }

    fun testNonWatchProcessRemainsPipeBased() {
        val (exitCode, output) = runNode(
            watchEnabled = false,
            script = "process.stdout.write('TTY:' + [process.stdin.isTTY, process.stdout.isTTY, process.stderr.isTTY].map(Boolean).join(':'))",
        )

        assertEquals(0, exitCode)
        assertTrue(output, output.contains("TTY:false:false:false"))
    }

    fun testWatchProcessCanBeStopped() {
        val commandLine = wtrProcessCommandLine(true)
            .withExePath("node")
            .withParameters(listOf("-e", "setInterval(() => {}, 1000)"))
        val processHandler = OSProcessHandler(commandLine)

        processHandler.startNotify()
        try {
            assertFalse("The Node process should still be running.", processHandler.waitFor(100))
            processHandler.destroyProcess()
            assertTrue("The PTY process should terminate when stopped.", processHandler.waitFor(5_000))
        } finally {
            if (!processHandler.isProcessTerminated) {
                processHandler.destroyProcess()
                processHandler.waitFor(5_000)
            }
        }
    }

    private fun runNode(watchEnabled: Boolean, script: String): Pair<Int?, String> {
        val output = StringBuilder()
        val commandLine = wtrProcessCommandLine(watchEnabled)
            .withExePath("node")
            .withParameters(listOf("-e", script))
        val processHandler = OSProcessHandler(commandLine)
        processHandler.addProcessListener(object : ProcessListener {
            override fun onTextAvailable(event: ProcessEvent, outputType: Key<*>) {
                output.append(event.text)
            }
        })

        processHandler.startNotify()
        try {
            assertTrue("The Node process should finish.", processHandler.waitFor(10_000))
            return processHandler.exitCode to output.toString()
        } finally {
            if (!processHandler.isProcessTerminated) {
                processHandler.destroyProcess()
                processHandler.waitFor(5_000)
            }
        }
    }
}