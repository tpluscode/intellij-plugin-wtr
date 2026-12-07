package com.github.tpluscode.wtr

import com.intellij.execution.ExecutionException
import com.intellij.execution.Executor
import com.intellij.execution.configurations.CommandLineState
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RunConfigurationBase
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.process.OSProcessHandler
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.javascript.nodejs.interpreter.NodeJsInterpreterRef
import com.intellij.javascript.nodejs.interpreter.local.NodeJsLocalInterpreter
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project

class WtrRunConfiguration(
    project: Project,
    factory: WtrConfigurationFactory,
    name: String,
) : RunConfigurationBase<WtrOptions>(project, factory, name) {
    public override fun getOptions(): WtrOptions = super.getOptions() as WtrOptions

    override fun getConfigurationEditor(): SettingsEditor<out RunConfiguration> = WtrSettingsEditor(project)

    override fun checkConfiguration() {
        try {
            buildCommandLine()
        } catch (exception: IllegalArgumentException) {
            throw RuntimeConfigurationError(exception.message ?: "Invalid Web Test Runner configuration.")
        }
    }

    override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState {
        val command = try {
            buildCommandLine()
        } catch (exception: IllegalArgumentException) {
            throw ExecutionException(exception.message ?: "Invalid Web Test Runner configuration.", exception)
        }

        return object : CommandLineState(environment) {
            override fun startProcess(): ProcessHandler {
                val commandLine = GeneralCommandLine()
                    .withExePath(command.nodeExecutable)
                    .withWorkDirectory(command.workingDirectory.toFile())
                    .withParameters(command.arguments)
                    .withEnvironment(command.environmentVariables)
                return OSProcessHandler(commandLine)
            }
        }
    }

    override fun getIcon() = WtrIcons.WTR

    private fun buildCommandLine(): WtrCommandLine = WtrCommandLineBuilder.build(
        options,
        project.basePath,
        resolveNodeExecutable(),
    )

    private fun resolveNodeExecutable(): String {
        val referenceName = options.nodeInterpreter.takeIf(String::isNotEmpty)
        val interpreter = try {
            NodeJsInterpreterRef.create(referenceName).resolve(project)
        } catch (exception: Exception) {
            if (referenceName != null) return referenceName
            throw IllegalArgumentException("Unable to resolve the project Node.js interpreter.", exception)
        }
        val localInterpreter = NodeJsLocalInterpreter.tryCast(interpreter)
            ?: throw IllegalArgumentException("Only local Node.js interpreters are supported by Web Test Runner.")
        return localInterpreter.interpreterSystemDependentPath
    }
}