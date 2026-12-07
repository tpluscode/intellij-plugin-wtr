package com.github.tpluscode.wtr

import com.intellij.execution.DefaultExecutionResult
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.testframework.actions.AbstractRerunFailedTestsAction
import com.intellij.execution.testframework.sm.SMTestRunnerConnectionUtil
import com.intellij.execution.testframework.sm.runner.SMTRunnerConsoleProperties
import com.intellij.execution.testframework.sm.runner.SMTestProxy
import com.intellij.execution.testframework.sm.runner.ui.SMTRunnerConsoleView
import com.intellij.execution.ui.ConsoleView
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.ui.ComponentContainer
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.UIUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue

class WtrRerunFailedTestsActionTest : BasePlatformTestCase() {
    fun testRestartActionsIncludeRerunFailedTests() {
        val configuration = WtrRunConfiguration(
            myFixture.project,
            WtrConfigurationFactory(WtrConfigurationType()),
            "Web Test Runner",
        )
        val properties = object : SMTRunnerConsoleProperties(
            configuration,
            "Web Test Runner",
            DefaultRunExecutor.getRunExecutorInstance(),
        ) {
            override fun createRerunFailedTestsAction(consoleView: ConsoleView): AbstractRerunFailedTestsAction =
                WtrRerunFailedTestsAction(consoleView as ComponentContainer)
        }
        lateinit var console: SMTRunnerConsoleView
        UIUtil.invokeAndWaitIfNeeded {
            console = SMTestRunnerConnectionUtil.createConsole("Web Test Runner", properties) as SMTRunnerConsoleView
        }

        try {
            val existingAction = object : AnAction() {
                override fun actionPerformed(event: AnActionEvent) = Unit
            }
            val executionResult = DefaultExecutionResult()
            executionResult.setActions(existingAction)
            registerWtrRerunFailedTestsAction(properties, console, executionResult)

            assertEquals(1, executionResult.actions.size)
            assertSame(existingAction, executionResult.actions[0])
            assertEquals(1, executionResult.restartActions.size)
            assertTrue(executionResult.restartActions[0] is WtrRerunFailedTestsAction)

            val rerunAction = executionResult.restartActions[0] as WtrRerunFailedTestsAction
            val dataContext = DataContext { dataId ->
                if (dataId == CommonDataKeys.PROJECT.name) myFixture.project else null
            }
            val event = AnActionEvent.createEvent(dataContext, Presentation(), "", ActionUiKind.NONE, null)

            val failedTest = SMTestProxy("failed test", false, null)
            failedTest.setTestFailed("Failure", null, false)
            console.resultsViewer.testsRootNode.addChild(failedTest)

            rerunAction.update(event)
            assertTrue(event.presentation.isEnabled)
        } finally {
            Disposer.dispose(console)
        }
    }

    fun testResolvesConfigurationFromFailedTestRerunProfile() {
        val configuration = WtrRunConfiguration(
            myFixture.project,
            WtrConfigurationFactory(WtrConfigurationType()),
            "Web Test Runner",
        )
        val rerunProfile = object : WtrRerunProfileMarker {
            override val wtrConfiguration = configuration
        }

        assertSame(configuration, wtrRunConfigurationFrom(rerunProfile))
    }
}