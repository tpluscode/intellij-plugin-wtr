package com.github.tpluscode.wtr

import com.intellij.execution.DefaultExecutionResult
import com.intellij.execution.ExecutionException
import com.intellij.execution.ExecutionResult
import com.intellij.execution.Executor
import com.intellij.execution.testframework.actions.AbstractRerunFailedTestsAction
import com.intellij.execution.configurations.CommandLineState
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PtyCommandLine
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
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComponentContainer
import java.nio.file.Files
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
            buildCommandLine(allowMissingRunner = true)
        } catch (exception: IllegalArgumentException) {
            throw RuntimeConfigurationError(exception.message ?: "Invalid Web Test Runner configuration.")
        }
    }

    override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState {
        return object : CommandLineState(environment) {
            private var reporterBridge: WtrReporterConfigBridge? = null
            private var debugSourceFiles: List<Path> = emptyList()

            override fun startProcess(): ProcessHandler {
                var bridge: WtrReporterConfigBridge? = null
                try {
                    val debugMode = environment.executor.id == WTR_DEBUG_EXECUTOR_ID &&
                        WtrOptionalFeatures.EP_NAME.extensionList.any(WtrOptionalFeatures::supportsBrowserDebug)
                    val ideCoverageEnabled = wtrCoverageEnabled(environment.executor.id)
                    val filesOverride = failedTestFileOverride ?: options.mochaTestFile
                        .takeIf(String::isNotBlank)
                        ?.let(::listOf)
                    val baseCommand = buildCommandLine(
                        filesOverride = filesOverride,
                        forceIdeBrowserDebugging = debugMode,
                        ideCoverageEnabled = ideCoverageEnabled,
                    )
                    val createdBridge = WtrReporterConfigBridge.create(
                        baseCommand.workingDirectory,
                        options.configPath,
                        options.additionalArguments,
                        filesOverride,
                        filesOverride?.let { options.updateSnapshots },
                        baseCommand.watchOverride,
                        debugMode,
                        baseCommand.coverageOverride,
                    )
                    bridge = createdBridge
                    val command = buildCommandLine(
                        createdBridge.configFile,
                        filesOverride,
                        forceIdeBrowserDebugging = debugMode,
                        ideCoverageEnabled = ideCoverageEnabled,
                    )
                    val sourceFiles = command.filePatterns.mapNotNull { pattern ->
                        val file = runCatching { Path.of(pattern) }.getOrNull() ?: return@mapNotNull null
                        (if (file.isAbsolute) file else command.workingDirectory.resolve(file))
                            .toAbsolutePath()
                            .normalize()
                            .takeIf(Files::isRegularFile)
                    }
                    debugSourceFiles = sourceFiles
                    val commandLine = wtrProcessCommandLine(command.watchOverride)
                        .withExePath(command.nodeExecutable)
                        .withWorkDirectory(command.workingDirectory.toFile())
                        .withParameters(command.arguments)
                        .withEnvironment(command.environmentVariables)
                    val bridgeToClose = createdBridge
                    return OSProcessHandler(commandLine).also { processHandler ->
                        reporterBridge = bridgeToClose
                        processHandler.addProcessListener(object : ProcessListener {
                            override fun processTerminated(event: ProcessEvent) {
                                bridgeToClose.coverageReportPath?.let { reportPath ->
                                    WtrOptionalFeatures.EP_NAME.extensionList.forEach {
                                        it.importCoverageReport(
                                            project,
                                            reportPath,
                                            baseCommand.workingDirectory,
                                            bridgeToClose.coverageExpected,
                                        )
                                    }
                                }
                                bridgeToClose.close()
                                reporterBridge = null
                            }
                        })
                        val fileRunPath = options.mochaTestFile.takeIf(String::isNotBlank)?.let { path ->
                            Path.of(path).let { if (it.isAbsolute) it else command.workingDirectory.resolve(it) }
                        }
                        val isTopLevelDescribeRun = fileRunPath != null &&
                            WtrOptionalFeatures.EP_NAME.extensionList.any {
                                it.isTopLevelDescribeInFile(
                                    environment.dataContext?.let { dataContext -> CommonDataKeys.PSI_ELEMENT.getData(dataContext) },
                                    fileRunPath,
                                )
                            }
                        if (failedTestFileOverride == null && fileRunPath != null && !isTopLevelDescribeRun) {
                            WtrRerunScopeNotification.showFileRun(project, options.updateSnapshots)
                        }
                    }
                } catch (exception: Exception) {
                    bridge?.close()
                    throw ExecutionException(exception.message ?: "Unable to start Web Test Runner.", exception)
                }
            }

            override fun execute(executor: Executor, runner: ProgramRunner<*>): ExecutionResult {
                val processHandler = startProcess()
                return try {
                    val consoleMode = wtrConsoleMode(executor.id)
                    val properties = object : SMTRunnerConsoleProperties(this@WtrRunConfiguration, "Web Test Runner", executor) {
                        override fun createRerunFailedTestsAction(consoleView: ConsoleView): AbstractRerunFailedTestsAction =
                            WtrRerunFailedTestsAction(consoleView as ComponentContainer)
                    }
                    val console = SMTestRunnerConnectionUtil.createAndAttachConsole("Web Test Runner", processHandler, properties)
                    val testConsole = console as? SMTRunnerConsoleView
                        ?: throw ExecutionException("Unable to create the Web Test Runner test console.")
                    if (consoleMode == WtrConsoleMode.DEBUG_TEST_TREE) {
                        val bridge = checkNotNull(reporterBridge)
                        WtrOptionalFeatures.EP_NAME.extensionList
                            .filter(WtrOptionalFeatures::supportsBrowserDebug)
                            .forEach {
                                it.startBrowserDebugSession(
                                    project,
                                    processHandler,
                                    checkNotNull(bridge.ideBrowserLauncherToken),
                                    checkNotNull(bridge.ideBrowserLauncherReadyDirectory),
                                    checkNotNull(bridge.ideBrowserLauncherSourceRootFile),
                                    debugSourceFiles,
                                    options.emulateBrowserFocus,
                                )
                            }
                    }
                    val result = DefaultExecutionResult(
                        console,
                        processHandler,
                        *createActions(console, processHandler, executor),
                    )
                    if (consoleMode == WtrConsoleMode.RUN_TEST_TREE) {
                        registerWtrRerunFailedTestsAction(properties, testConsole, result)
                    }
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

    @Suppress("DEPRECATION")
    private fun buildCommandLine(
        configPathOverride: Path? = null,
        filesOverride: List<String>? = null,
        forceIdeBrowserDebugging: Boolean = false,
        ideCoverageEnabled: Boolean = false,
        allowMissingRunner: Boolean = false,
    ): WtrCommandLine {
        validateMochaScope()
        return WtrCommandLineBuilder.build(
            options,
            project.basePath,
            resolveNodeExecutable(),
            configPathOverride,
            filesOverride ?: options.mochaTestFile.takeIf(String::isNotBlank)?.let(::listOf),
            forceIdeBrowserDebugging,
            ideCoverageEnabled,
            allowMissingRunner,
        )
    }

    private fun validateMochaScope() {
        val testFile = options.mochaTestFile.takeIf(String::isNotBlank) ?: return

        require(options.files.trim() == testFile) {
            "The Web Test Runner file selection was changed. Recreate it from the test declaration."
        }
        require(options.group.isBlank()) {
            "A Web Test Runner file selection cannot be run with a test group. Clear the group field."
        }
        require(options.additionalArguments.isBlank()) {
            "A Web Test Runner file selection cannot be safely narrowed while additional arguments are set. Clear them first."
        }
    }

    internal fun configureFailedTestRerun(files: List<String>, updateSnapshots: Boolean) {
        failedTestFileOverride = files
        options.updateSnapshots = updateSnapshots
    }

    private fun resolveNodeExecutable(): String {
        return WtrNodeInterpreterReference.resolveLocalExecutable(options.nodeInterpreter)
    }
}

internal fun wtrProcessCommandLine(watchEnabled: Boolean): GeneralCommandLine =
    if (watchEnabled) PtyCommandLine().withConsoleMode(false) else GeneralCommandLine()

internal enum class WtrConsoleMode {
    RUN_TEST_TREE,
    DEBUG_TEST_TREE,
}

internal fun wtrConsoleMode(executorId: String): WtrConsoleMode =
    if (executorId == WTR_DEBUG_EXECUTOR_ID &&
        WtrOptionalFeatures.EP_NAME.extensionList.any(WtrOptionalFeatures::supportsBrowserDebug)
    ) WtrConsoleMode.DEBUG_TEST_TREE else WtrConsoleMode.RUN_TEST_TREE

internal fun wtrCoverageEnabled(executorId: String): Boolean =
    WtrOptionalFeatures.EP_NAME.extensionList.any { it.isCoverageExecutor(executorId) }