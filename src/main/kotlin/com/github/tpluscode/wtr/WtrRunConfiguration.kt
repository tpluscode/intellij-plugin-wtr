package com.github.tpluscode.wtr

import com.intellij.execution.DefaultExecutionResult
import com.intellij.execution.ExecutionException
import com.intellij.execution.ExecutionResult
import com.intellij.execution.Executor
import com.intellij.execution.testframework.actions.AbstractRerunFailedTestsAction
import com.intellij.execution.configurations.CommandLineState
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RunConfigurationBase
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.process.OSProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.ProgramRunner
import com.intellij.execution.ui.ConsoleView
import com.intellij.execution.testframework.sm.SMTestRunnerConnectionUtil
import com.intellij.execution.testframework.sm.runner.SMTRunnerConsoleProperties
import com.intellij.execution.testframework.sm.runner.ui.SMTRunnerConsoleView
import com.intellij.javascript.nodejs.interpreter.NodeJsInterpreterRef
import com.intellij.javascript.nodejs.interpreter.local.NodeJsLocalInterpreter
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComponentContainer
import java.nio.file.Path

class WtrRunConfiguration(
    project: Project,
    factory: WtrConfigurationFactory,
    name: String,
) : RunConfigurationBase<WtrOptions>(project, factory, name) {
    private var failedTestFileOverride: List<String>? = null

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
        return object : CommandLineState(environment) {
            private var reporterBridge: WtrReporterConfigBridge? = null

            override fun startProcess(): ProcessHandler {
                var bridge: WtrReporterConfigBridge? = null
                try {
                    val filesOverride = failedTestFileOverride
                    val baseCommand = buildCommandLine(filesOverride = filesOverride)
                    val createdBridge = WtrReporterConfigBridge.create(
                        baseCommand.workingDirectory,
                        options.configPath,
                        options.additionalArguments,
                        filesOverride,
                        filesOverride?.let { options.updateSnapshots },
                    )
                    bridge = createdBridge
                    val command = buildCommandLine(createdBridge.configFile, filesOverride)
                    val commandLine = GeneralCommandLine()
                        .withExePath(command.nodeExecutable)
                        .withWorkDirectory(command.workingDirectory.toFile())
                        .withParameters(command.arguments)
                        .withEnvironment(command.environmentVariables)
                    val bridgeToClose = createdBridge
                    return OSProcessHandler(commandLine).also { processHandler ->
                        reporterBridge = bridgeToClose
                        processHandler.addProcessListener(object : ProcessListener {
                            override fun processTerminated(event: ProcessEvent) {
                                bridgeToClose.close()
                                reporterBridge = null
                            }
                        })
                    }
                } catch (exception: Exception) {
                    bridge?.close()
                    throw ExecutionException(exception.message ?: "Unable to start Web Test Runner.", exception)
                }
            }

            override fun execute(executor: Executor, runner: ProgramRunner<*>): ExecutionResult {
                val processHandler = startProcess()
                return try {
                    val properties = object : SMTRunnerConsoleProperties(this@WtrRunConfiguration, "Web Test Runner", executor) {
                        override fun createRerunFailedTestsAction(consoleView: ConsoleView): AbstractRerunFailedTestsAction =
                            WtrRerunFailedTestsAction(consoleView as ComponentContainer)
                    }
                    val console = SMTestRunnerConnectionUtil.createAndAttachConsole("Web Test Runner", processHandler, properties)
                    val testConsole = console as? SMTRunnerConsoleView
                        ?: throw ExecutionException("Unable to create the Web Test Runner test console.")
                    val result = DefaultExecutionResult(
                        console,
                        processHandler,
                        *createActions(console, processHandler, executor),
                    )
                    registerWtrRerunFailedTestsAction(
                        properties,
                        testConsole,
                        result,
                    )
                    result
                } catch (exception: ExecutionException) {
                    reporterBridge?.close()
                    reporterBridge = null
                    processHandler.destroyProcess()
                    throw exception
                }
            }
        }
    }

    override fun getIcon() = WtrIcons.WTR

    private fun buildCommandLine(
        configPathOverride: Path? = null,
        filesOverride: List<String>? = null,
    ): WtrCommandLine = WtrCommandLineBuilder.build(
        options,
        project.basePath,
        resolveNodeExecutable(),
        configPathOverride,
        filesOverride,
    )

    internal fun configureFailedTestRerun(files: List<String>, updateSnapshots: Boolean) {
        failedTestFileOverride = files
        options.updateSnapshots = updateSnapshots
    }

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