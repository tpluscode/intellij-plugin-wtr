package com.github.tpluscode.wtr

import com.intellij.execution.DefaultExecutionResult
import com.intellij.execution.Executor
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.testframework.actions.AbstractRerunFailedTestsAction
import com.intellij.execution.testframework.sm.runner.SMTestProxy
import com.intellij.execution.testframework.sm.runner.SMTRunnerConsoleProperties
import com.intellij.execution.testframework.sm.runner.ui.SMTRunnerConsoleView
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComponentContainer
import com.intellij.openapi.ui.Messages
import java.nio.file.Path
import java.nio.file.Paths

internal fun registerWtrRerunFailedTestsAction(
    properties: SMTRunnerConsoleProperties,
    console: SMTRunnerConsoleView,
    executionResult: DefaultExecutionResult,
) {
    val rerunAction = properties.createRerunFailedTestsAction(console) ?: return
    rerunAction.init(properties)
    rerunAction.setModelProvider(console::getResultsViewer)
    executionResult.setRestartActions(*executionResult.restartActions, rerunAction)
}

internal interface WtrRerunProfileMarker {
    val wtrConfiguration: WtrRunConfiguration
}

internal fun wtrRunConfigurationFrom(profile: Any?): WtrRunConfiguration? = when (profile) {
    is WtrRunConfiguration -> profile
    is WtrRerunProfileMarker -> profile.wtrConfiguration
    else -> null
}

class WtrRerunFailedTestsAction(consoleView: ComponentContainer) : AbstractRerunFailedTestsAction(consoleView) {
    protected override fun getRunProfile(environment: ExecutionEnvironment): MyRunProfile? {
        val configuration = wtrRunConfigurationFrom(environment.runProfile) ?: return null
        val options = configuration.options

        if (options.group.isNotBlank()) {
            showUnsafeRerunMessage(configuration.project, "Clear the Test group field before rerunning failed tests.")
            return null
        }
        if (options.additionalArguments.isNotBlank()) {
            showUnsafeRerunMessage(configuration.project, "Clear Additional arguments before rerunning failed tests so they cannot broaden the file selection.")
            return null
        }

        val workingDirectory = runCatching { resolveWorkingDirectory(configuration) }.getOrElse { exception ->
            showUnsafeRerunMessage(configuration.project, exception.message ?: "Unable to resolve the WTR working directory.")
            return null
        }
        val failedTests = getFailedTests(configuration.project)
        val smFailedTests = failedTests.filterIsInstance<SMTestProxy>()
        val files = if (smFailedTests.size == failedTests.size) {
            WtrFailedTestFiles.fromFailedTests(smFailedTests, workingDirectory)
        } else {
            null
        }
        if (files == null) {
            showUnsafeRerunMessage(
                configuration.project,
                "At least one failed test has no resolvable source file. No tests were rerun to avoid running the original broader selection.",
            )
            return null
        }

        val updateSnapshots = options.updateSnapshots
        val rerunConfiguration = configuration.clone() as? WtrRunConfiguration ?: return null
        rerunConfiguration.configureFailedTestRerun(files, updateSnapshots)
        WtrRerunScopeNotification.show(configuration.project, files.size, updateSnapshots)
        return object : MyRunProfile(rerunConfiguration), WtrRerunProfileMarker {
            override val wtrConfiguration = rerunConfiguration

            override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState? =
                rerunConfiguration.getState(executor, environment)
        }
    }

    private fun resolveWorkingDirectory(configuration: WtrRunConfiguration): Path {
        val projectBase = configuration.project.basePath?.let(Paths::get)
            ?: throw IllegalArgumentException("The project must have a base directory.")
        val configuredDirectory = configuration.options.workingDirectory.ifBlank { "." }
        return (if (Path.of(configuredDirectory).isAbsolute) Path.of(configuredDirectory) else projectBase.resolve(configuredDirectory))
            .toAbsolutePath()
            .normalize()
    }

    private fun showUnsafeRerunMessage(project: Project, reason: String) {
        Messages.showErrorDialog(
            project,
            "$reason WTR does not provide an individual-test filter; the IDE reruns whole files only.",
            "Cannot Safely Rerun Failed Web Test Runner Tests",
        )
    }
}