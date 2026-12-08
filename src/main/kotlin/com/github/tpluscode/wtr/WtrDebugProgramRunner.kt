package com.github.tpluscode.wtr

import com.intellij.execution.ExecutionManager
import com.intellij.execution.Executor
import com.intellij.execution.configurations.RunProfile
import com.intellij.execution.configurations.RunnerSettings
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.ProgramRunner
import com.intellij.execution.runners.executeState

internal const val WTR_DEBUG_EXECUTOR_ID = "Debug"

class WtrDebugProgramRunner : ProgramRunner<RunnerSettings> {
    override fun getRunnerId(): String = RUNNER_ID

    override fun canRun(executorId: String, profile: RunProfile): Boolean =
        executorId == WTR_DEBUG_EXECUTOR_ID && profile is WtrRunConfiguration

    override fun execute(environment: ExecutionEnvironment) {
        val state = environment.state ?: return
        ExecutionManager.getInstance(environment.project).startRunProfile(environment, state) { runProfileState ->
            executeState(runProfileState, environment, this)
        }
    }

    private companion object {
        const val RUNNER_ID = "WtrDebugProgramRunner"
    }
}