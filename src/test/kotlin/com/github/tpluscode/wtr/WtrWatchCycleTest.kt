package com.github.tpluscode.wtr

import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.process.OSProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.execution.testframework.actions.AbstractRerunFailedTestsAction
import com.intellij.execution.testframework.sm.SMTestRunnerConnectionUtil
import com.intellij.execution.testframework.sm.runner.SMTRunnerConsoleProperties
import com.intellij.execution.testframework.sm.runner.SMTestProxy
import com.intellij.execution.testframework.sm.runner.ui.SMTRunnerConsoleView
import com.intellij.execution.testframework.sm.runner.ui.TestResultsViewer
import com.intellij.execution.ui.ConsoleView
import com.intellij.openapi.ui.ComponentContainer
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.UIUtil
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class WtrWatchCycleTest : BasePlatformTestCase() {
    fun testNormalDebugResultsPopulateTheTestTreeAndFinishItsLifecycle() {
        val reporterPath = Path.of("src/main/resources/reporter.cjs").toAbsolutePath()
        val testFile = Path.of("test/fixtures/ide-browser-debug.test.js").toAbsolutePath()
        val script = """
            const reporter = require(${toJavaScriptString(reporterPath.toString())})();
            reporter.onTestRunFinished({ testRun: 1, sessions: [{
              testRun: 1,
              testFile: ${toJavaScriptString(testFile.toString())},
              browser: { name: 'Chrome/123' },
              testResults: {
                name: '',
                tests: [
                  { name: 'normal pass', passed: true, skipped: false, duration: 3 },
                  { name: 'normal failure', passed: false, skipped: false, error: { name: 'AssertionError', message: 'expected value' } },
                  { name: 'normal skip', passed: false, skipped: true },
                ],
                suites: [],
              },
              errors: [{ name: 'HookError', message: 'before hook failed' }],
            }] });
            setInterval(() => {}, 1000);
        """.trimIndent()
        val processHandler = OSProcessHandler(
            wtrProcessCommandLine(false)
                .withExePath("node")
                .withParameters(listOf("-e", script)),
        )
        val properties = object : SMTRunnerConsoleProperties(
            WtrRunConfiguration(myFixture.project, WtrConfigurationFactory(WtrConfigurationType()), "WTR debug result test"),
            "Web Test Runner",
            DefaultRunExecutor.getRunExecutorInstance(),
        ) {
            override fun createRerunFailedTestsAction(consoleView: ConsoleView): AbstractRerunFailedTestsAction =
                WtrRerunFailedTestsAction(consoleView as ComponentContainer)
        }
        lateinit var console: SMTRunnerConsoleView
        UIUtil.invokeAndWaitIfNeeded {
            console = SMTestRunnerConnectionUtil.createAndAttachConsole("Web Test Runner", processHandler, properties)
                as SMTRunnerConsoleView
        }
        val cycleFinished = CountDownLatch(1)
        console.resultsViewer.addEventsListener(object : TestResultsViewer.EventsListener {
            override fun onTestingFinished(sender: TestResultsViewer) {
                cycleFinished.countDown()
            }
        })

        try {
            processHandler.startNotify()
            assertTrue("The IDE should finish the Debug result cycle.", cycleFinished.await(5, TimeUnit.SECONDS))
            UIUtil.dispatchAllInvocationEvents()

            val tests = descendants(console.resultsViewer.testsRootNode).filterNot(SMTestProxy::isSuite)
            assertEquals(setOf("normal pass", "normal failure", "normal skip", "HookError"), tests.map(SMTestProxy::getName).toSet())
            assertTrue(tests.single { it.name == "normal pass" }.isPassed)
            assertTrue(tests.single { it.name == "normal failure" }.isDefect)
            assertTrue(tests.single { it.name == "normal skip" }.isIgnored)
            assertTrue(tests.single { it.name == "HookError" }.isDefect)
            assertFalse("The Debug test tree must not remain in progress.", console.resultsViewer.testsRootNode.isInProgress)
            assertFalse("Reporting results must not stop the WTR process.", processHandler.isProcessTerminated)
        } finally {
            if (!processHandler.isProcessTerminated) {
                processHandler.destroyProcess()
                processHandler.waitFor(5_000)
            }
            Disposer.dispose(console)
        }
    }

    fun testPassingWatchCycleFinishesAndReplacesPreviousFailure() {
        val reporterPath = Path.of("src/main/resources/reporter.cjs").toAbsolutePath()
        val script = """
            const reporter = require(${toJavaScriptString(reporterPath.toString())})();
            const session = (testRun, passed) => ({
              testRun,
              browser: { name: 'Chromium' },
              testResults: {
                name: '',
                tests: [{
                  name: 'recovers after a fix',
                  passed,
                  skipped: false,
                  ...(passed ? {} : { error: { message: 'initial failure' } }),
                }],
                suites: [],
              },
            });
            reporter.onTestRunFinished({ testRun: 1, sessions: [session(1, false)] });
            setTimeout(() => {
              reporter.onTestRunFinished({ testRun: 2, sessions: [session(2, true)] });
            }, 200);
            setInterval(() => {}, 1_000);
        """.trimIndent()
        val processHandler = OSProcessHandler(
            wtrProcessCommandLine(false)
                .withExePath("node")
                .withParameters(listOf("-e", script)),
        )
        val properties = object : SMTRunnerConsoleProperties(
            WtrRunConfiguration(myFixture.project, WtrConfigurationFactory(WtrConfigurationType()), "WTR watch test"),
            "Web Test Runner",
            DefaultRunExecutor.getRunExecutorInstance(),
        ) {
            override fun createRerunFailedTestsAction(consoleView: ConsoleView): AbstractRerunFailedTestsAction =
                WtrRerunFailedTestsAction(consoleView as ComponentContainer)
        }
        lateinit var console: SMTRunnerConsoleView
        UIUtil.invokeAndWaitIfNeeded {
            console = SMTestRunnerConnectionUtil.createAndAttachConsole("Web Test Runner", processHandler, properties)
                as SMTRunnerConsoleView
        }
        val completedCycles = CountDownLatch(2)
        console.resultsViewer.addEventsListener(object : TestResultsViewer.EventsListener {
            override fun onTestingFinished(sender: TestResultsViewer) {
                completedCycles.countDown()
            }
        })

        try {
            processHandler.startNotify()
            assertTrue("The IDE should finish both watch cycles.", completedCycles.await(10, TimeUnit.SECONDS))
            UIUtil.dispatchAllInvocationEvents()

            assertFalse("Watch mode must remain active after reporting the cycle.", processHandler.isProcessTerminated)
            assertFalse("The IDE test tree should stop showing Running tests.", console.resultsViewer.testsRootNode.isInProgress)
            val tests = descendants(console.resultsViewer.testsRootNode).filterNot(SMTestProxy::isSuite)
            assertEquals(1, tests.size)
            assertEquals("recovers after a fix", tests.single().name)
            assertTrue("The corrected test should be green.", tests.single().isPassed)
        } finally {
            if (!processHandler.isProcessTerminated) {
                processHandler.destroyProcess()
                processHandler.waitFor(5_000)
            }
            Disposer.dispose(console)
        }
    }

    private fun descendants(proxy: SMTestProxy): List<SMTestProxy> =
        proxy.children.flatMap { child -> listOf(child) + descendants(child) }

    private fun toJavaScriptString(value: String): String =
        "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""
}