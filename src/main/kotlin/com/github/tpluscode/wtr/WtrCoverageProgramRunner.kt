package com.github.tpluscode.wtr

import com.intellij.coverage.CoverageExecutor
import com.intellij.execution.ExecutionManager
import com.intellij.execution.configurations.RunProfile
import com.intellij.execution.configurations.RunnerSettings
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.ProgramRunner
import com.intellij.execution.runners.executeState

class WtrCoverageProgramRunner : ProgramRunner<RunnerSettings> {
    override fun getRunnerId(): String = "WtrCoverageProgramRunner"

    override fun canRun(executorId: String, profile: RunProfile): Boolean =
        executorId == CoverageExecutor.EXECUTOR_ID && profile is WtrRunConfiguration

    override fun execute(environment: ExecutionEnvironment) {
        val state = environment.state ?: return
        ExecutionManager.getInstance(environment.project).startRunProfile(environment, state) { runProfileState ->
            executeState(runProfileState, environment, this)
        }
    }
}