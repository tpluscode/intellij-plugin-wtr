package com.github.tpluscode.wtr

import com.intellij.execution.ExecutionListener
import com.intellij.execution.ExecutionManager
import com.intellij.execution.Executor
import com.intellij.execution.ProgramRunnerUtil
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.execution.ui.RunContentManager
import com.intellij.javascript.debugger.JavaScriptDebugProcess
import com.intellij.javascript.debugger.execution.JavaScriptDebugConfiguration
import com.intellij.javascript.debugger.execution.JavascriptDebugConfigurationType
import com.intellij.javascript.debugger.execution.RemoteUrlMappingBean
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.xdebugger.XDebugSession
import com.intellij.xdebugger.XDebuggerManager
import org.jetbrains.wip.WipVm
import org.jetbrains.wip.protocol.browser.Close as CloseBrowser
import org.jetbrains.wip.protocol.emulation.SetFocusEmulationEnabled
import org.jetbrains.wip.protocol.page.Close as ClosePage
import org.jetbrains.wip.protocol.page.Navigate
import java.net.URI
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.Base64
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal fun wtrIdeBrowserDebugConfigurationName(token: String, sessionId: String): String {
    val identity = "$token\u0000$sessionId".toByteArray(StandardCharsets.UTF_8)
    val suffix = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(identity))
    return "WTR Browser Debug $suffix"
}

internal class WtrIdeBrowserDebugSession(
    private val project: Project,
    private val wtrProcess: ProcessHandler,
    private val token: String,
    private val readyDirectory: Path,
    private val sourceRootFile: Path,
    private val sourceFiles: List<Path>,
    private val emulateBrowserFocus: Boolean,
) : Disposable {
    private val parser = WtrIdeBrowserSessionParser(token)
    private val warningParser = WtrDebugWarningParser()
    private val lifecycle = WtrDebugSessionLifecycle<JavaScriptDebugConfiguration, ProcessHandler, WtrIdeBrowserSession>()
    private val sessionProcesses = WtrIdeBrowserSessionProcessRegistry<ProcessHandler>()
    private val sessionByConfiguration = Collections.synchronizedMap(IdentityHashMap<JavaScriptDebugConfiguration, WtrIdeBrowserSession>())
    private val listenerDisposable = Disposer.newDisposable("WTR IDE browser launcher debug session")

    init {
        project.messageBus.connect(listenerDisposable).subscribe(
            ExecutionManager.EXECUTION_TOPIC,
            object : ExecutionListener {
                override fun processStarted(executorId: String, environment: ExecutionEnvironment, processHandler: ProcessHandler) {
                    val configuration = environment.runProfile as? JavaScriptDebugConfiguration ?: return
                    if (!lifecycle.ownsConfiguration(configuration)) return
                    val session = sessionByConfiguration.remove(configuration)
                    val start = lifecycle.processStarted(configuration, processHandler)
                    if (!start.accepted) {
                        stopDebuggerProcess(processHandler)
                        disposeListenerIfSettled()
                        return
                    }
                    processHandler.addProcessListener(object : ProcessListener {
                        override fun processTerminated(event: ProcessEvent) {
                            session?.let { sessionProcesses.processTerminated(it.sessionId, processHandler) }
                            lifecycle.processTerminated(configuration, processHandler)
                            disposeListenerIfSettled()
                        }
                    })
                    if (session != null && !sessionProcesses.register(session.sessionId, processHandler)) {
                        lifecycle.processStopping(processHandler)
                        stopDebuggerProcess(processHandler)
                        disposeListenerIfSettled()
                        return
                    }
                    if (lifecycle.isDisposed) {
                        stopDebuggerProcess(processHandler)
                    } else if (session != null) {
                        if (emulateBrowserFocus) {
                            emulateFocusAndNavigate(session, processHandler, start.shouldLaunchNext)
                        } else {
                            acknowledgeDebuggerStarted(session.sessionId)
                            if (start.shouldLaunchNext) launchNextDebugger()
                        }
                    } else {
                        val message = "Unable to identify the WTR session for the IDE JavaScript debugger."
                        report(message)
                        processHandler.destroyProcess()
                    }
                }

                override fun processNotStarted(executorId: String, environment: ExecutionEnvironment, cause: Throwable) {
                    val configuration = environment.runProfile as? JavaScriptDebugConfiguration ?: return
                    if (!lifecycle.ownsConfiguration(configuration)) return
                    val session = sessionByConfiguration.remove(configuration)
                    val failure = lifecycle.failedToStart(configuration)
                    failure.processes.forEach(::stopDebuggerProcess)
                    session?.let { acknowledgeDebuggerFailure(it.sessionId, cause.message ?: "unknown error") }
                    report("Unable to start the IDE JavaScript debugger: ${cause.message ?: "unknown error"}")
                    disposeListenerIfSettled()
                    if (failure.shouldLaunchNext) launchNextDebugger()
                }
            },
        )
        wtrProcess.addProcessListener(object : ProcessListener {
            override fun onTextAvailable(event: ProcessEvent, outputType: Key<*>) {
                warningParser.accept(event.text)?.let(::report)
                parser.accept(event.text).forEach { launcherEvent ->
                    when (launcherEvent) {
                        is WtrIdeBrowserLauncherEvent.SessionStarted -> {
                            lifecycle.enqueueTargets(listOf(launcherEvent.session))
                            launchNextDebugger()
                        }
                        is WtrIdeBrowserLauncherEvent.SessionStopped -> stopDebuggerSession(launcherEvent.sessionId)
                        WtrIdeBrowserLauncherEvent.RunStopped -> dispose()
                    }
                }
            }

            override fun processTerminated(event: ProcessEvent) {
                dispose()
            }
        })
    }

    private fun launchNextDebugger() {
        if (lifecycle.isDisposed || project.isDisposed || wtrProcess.isProcessTerminated) return
        val target = lifecycle.nextTarget() ?: return
        launchDebugger(target)
    }

    private fun launchDebugger(target: WtrIdeBrowserSession) {
        if (lifecycle.isDisposed || project.isDisposed || wtrProcess.isProcessTerminated) return
        var configuration: JavaScriptDebugConfiguration? = null
        try {
            configuration = createDebugConfiguration(target)
            if (!lifecycle.registerConfiguration(configuration)) {
                val shouldLaunchNext = lifecycle.launchFailedBeforeConfiguration()
                if (!lifecycle.isDisposed) {
                    acknowledgeDebuggerFailure(target.sessionId, "the debugger configuration could not be registered")
                    report("Unable to register an IDE JavaScript debugger for the WTR session.")
                }
                if (shouldLaunchNext) launchNextDebugger()
                return
            }
            sessionByConfiguration[configuration] = target
            val debugExecutor = Executor.EXECUTOR_EXTENSION_NAME.extensionList
                .firstOrNull { it.id == WTR_DEBUG_EXECUTOR_ID }
                ?: throw IllegalStateException("The IDE JavaScript Debug executor is unavailable.")
            val environment = ExecutionEnvironmentBuilder.createOrNull(project, debugExecutor, configuration)?.build()
                ?: throw IllegalStateException("The IDE cannot create a JavaScript Debug session for the WTR page.")
            ProgramRunnerUtil.executeConfiguration(environment, false, true)
        } catch (exception: Exception) {
            val failure = configuration?.let(lifecycle::failedToStart)
            failure?.processes.orEmpty().forEach(::stopDebuggerProcess)
            configuration?.let(sessionByConfiguration::remove)
            val shouldLaunchNext = failure?.shouldLaunchNext ?: lifecycle.launchFailedBeforeConfiguration()
            if (!lifecycle.isDisposed) {
                acknowledgeDebuggerFailure(target.sessionId, exception.message ?: "unknown error")
                report("Unable to start the IDE JavaScript debugger: ${exception.message ?: "unknown error"}")
            }
            disposeListenerIfSettled()
            if (shouldLaunchNext) launchNextDebugger()
        }
    }

    private fun createDebugConfiguration(target: WtrIdeBrowserSession): JavaScriptDebugConfiguration {
        val sourceRoot = readSourceRoot()
        val type = JavascriptDebugConfigurationType.getTypeInstance()
        val factory: ConfigurationFactory = type.configurationFactories.firstOrNull()
            ?: throw IllegalStateException("The IDE JavaScript Debug configuration factory is unavailable.")
        return JavaScriptDebugConfiguration(
            project,
            factory,
            wtrIdeBrowserDebugConfigurationName(token, target.sessionId),
        ).apply {
            uri = wtrIdeBrowserInitialUrl(target.url, emulateBrowserFocus)
            isUseFirstLineBreakpoints = true
            applyWtrIdeBrowserSourceMappings(this, target.url, sourceRoot, sourceFiles)
        }
    }

    private fun readSourceRoot(): Path {
        val value = Files.readString(sourceRootFile).trim()
        if (value.isEmpty()) throw IllegalStateException("The WTR source root is unavailable.")
        return Path.of(value).toAbsolutePath().normalize()
    }

    private fun emulateFocusAndNavigate(
        target: WtrIdeBrowserSession,
        processHandler: ProcessHandler,
        shouldLaunchNext: Boolean,
    ) {
        val debugProcess = if (project.isDisposed) {
            null
        } else {
            XDebuggerManager.getInstance(project).debugSessions
                .firstOrNull { it.debugProcess.processHandler === processHandler }
                ?.debugProcess as? JavaScriptDebugProcess<*>
        }
        val vmConnection = debugProcess?.connection
        if (vmConnection == null) {
            failFocusEmulation(target, processHandler, "the IDE JavaScript debugger connection is unavailable")
            return
        }

        vmConnection.opened()
            .onSuccess { vm ->
                if (vm !is WipVm) {
                    failFocusEmulation(target, processHandler, "the connected browser does not support Chrome DevTools Protocol")
                    return@onSuccess
                }
                vm.ready()
                    .onSuccess {
                        runWtrFocusEmulationHandshake(
                            target.url,
                            enableFocus = { onSuccess, onFailure ->
                                vm.commandProcessor.send(SetFocusEmulationEnabled(true))
                                    .onSuccess { onSuccess() }
                                    .onError { onFailure(it.message ?: "Chrome rejected focus emulation") }
                            },
                            navigate = { url, onSuccess, onFailure ->
                                vm.commandProcessor.send(Navigate(url))
                                    .onSuccess { onSuccess() }
                                    .onError { onFailure(it.message ?: "Chrome rejected WTR session navigation") }
                            },
                            onReady = {
                                ApplicationManager.getApplication().invokeLater {
                                    if (
                                        lifecycle.isDisposed || project.isDisposed || wtrProcess.isProcessTerminated ||
                                        !sessionProcesses.isActive(target.sessionId, processHandler)
                                    ) {
                                        stopDebuggerProcess(processHandler)
                                    } else {
                                        acknowledgeDebuggerStarted(target.sessionId)
                                        if (shouldLaunchNext) launchNextDebugger()
                                    }
                                }
                            },
                            onFailure = { message -> failFocusEmulation(target, processHandler, message) },
                        )
                    }
                    .onError { failFocusEmulation(target, processHandler, it.message ?: "the browser debugger did not become ready") }
            }
            .onError { failFocusEmulation(target, processHandler, it.message ?: "the browser debugger connection failed") }
    }

    private fun failFocusEmulation(target: WtrIdeBrowserSession, processHandler: ProcessHandler, message: String) {
        if (
            lifecycle.isDisposed || project.isDisposed || wtrProcess.isProcessTerminated ||
            !sessionProcesses.isActive(target.sessionId, processHandler)
        ) return
        acknowledgeDebuggerFailure(target.sessionId, message)
        report("Unable to emulate browser focus for the WTR session: $message")
        processHandler.destroyProcess()
    }

    private fun acknowledgeDebuggerStarted(sessionId: String) {
        writeAcknowledgement(sessionId, "ready:$token:${sessionKey(sessionId)}")
    }

    private fun acknowledgeDebuggerFailure(sessionId: String, message: String) {
        writeAcknowledgement(
            sessionId,
            "error:$token:${sessionKey(sessionId)}:${message.replace('\n', ' ').replace('\r', ' ')}",
        )
    }

    private fun writeAcknowledgement(sessionId: String, value: String) {
        val acknowledgementFile = readyDirectory.resolve("${sessionKey(sessionId)}.ready")
        runCatching { Files.writeString(acknowledgementFile, value) }
            .onFailure { exception ->
                report("Unable to acknowledge the IDE browser startup to WTR: ${exception.message ?: "file write failed"}")
                if (!wtrProcess.isProcessTerminated) wtrProcess.destroyProcess()
            }
    }

    private fun sessionKey(sessionId: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(sessionId.toByteArray(StandardCharsets.UTF_8))

    private fun report(message: String) {
        if (project.isDisposed) return
        NotificationGroupManager.getInstance()
            .getNotificationGroup("Web Test Runner Debug")
            .createNotification("WTR Debug", message, NotificationType.WARNING)
            .notify(project)
    }

    private fun disposeListenerIfSettled() {
        if (lifecycle.isSettled) Disposer.dispose(listenerDisposable)
    }

    private fun stopDebuggerSession(sessionId: String) {
        sessionProcesses.stopSession(sessionId)?.let { processHandler ->
            lifecycle.processStopping(processHandler)
            stopDebuggerProcess(processHandler)
        }
    }

    private fun stopDebuggerProcess(processHandler: ProcessHandler) {
        val stop = {
            val debugSession = if (project.isDisposed) {
                null
            } else {
                XDebuggerManager.getInstance(project).debugSessions
                    .firstOrNull { it.debugProcess.processHandler === processHandler }
            }
            val debugExecutor = Executor.EXECUTOR_EXTENSION_NAME.extensionList
                .firstOrNull { it.id == WTR_DEBUG_EXECUTOR_ID }
            stopWtrDebugProcess(
                processHandler,
                debugSession,
                closeBrowserPage = { onClosed ->
                    requestOwnedChromeBrowserClose(debugSession) {
                        if (ApplicationManager.getApplication().isDispatchThread || project.isDisposed) {
                            onClosed()
                        } else {
                            ApplicationManager.getApplication().invokeLater { onClosed() }
                        }
                    }
                },
                closeRunContent = {
                    if (!project.isDisposed && debugExecutor != null) {
                        val contentManager = RunContentManager.getInstance(project)
                        contentManager.findContentDescriptor(debugExecutor, processHandler)
                            ?.let { contentManager.removeRunContent(debugExecutor, it) }
                    }
                },
            )
        }
        val application = ApplicationManager.getApplication()
        if (application.isDispatchThread || project.isDisposed) stop() else application.invokeLater { stop() }
    }

    private fun requestOwnedChromeBrowserClose(debugSession: XDebugSession?, onClosed: () -> Unit) {
        val debugProcess = debugSession?.debugProcess as? JavaScriptDebugProcess<*>
        val connection = debugProcess?.connection
        if (connection == null) {
            onClosed()
            return
        }

        val closeCompleted = AtomicBoolean(false)
        val finish = {
            if (closeCompleted.compareAndSet(false, true)) onClosed()
        }
        AppExecutorUtil.getAppScheduledExecutorService().schedule(finish, 2, TimeUnit.SECONDS)
        connection.opened()
            .onSuccess { vm ->
                if (vm !is WipVm) {
                    finish()
                } else {
                    vm.commandProcessor.send(CloseBrowser())
                        .onSuccess { finish() }
                        .onError {
                            vm.commandProcessor.send(ClosePage())
                                .onSuccess { finish() }
                                .onError { finish() }
                        }
                }
            }
            .onError { finish() }
    }

    override fun dispose() {
        val processes = lifecycle.dispose() ?: return
        sessionProcesses.dispose()
        sessionByConfiguration.clear()
        processes.forEach(::stopDebuggerProcess)
        disposeListenerIfSettled()
    }
}

internal fun wtrIdeBrowserSourceMappings(
    url: String,
    sourceRoot: Path,
    sourceFiles: List<Path> = emptyList(),
): List<RemoteUrlMappingBean> {
    val uri = URI.create(url)
    val remoteOrigin = "${uri.scheme}://${uri.rawAuthority}"
    val normalizedSourceRoot = sourceRoot.toAbsolutePath().normalize()
    val selectedFileMappings = sourceFiles.flatMap { sourceFile ->
        val localFile = sourceFile.toAbsolutePath().normalize()
        if (!localFile.startsWith(normalizedSourceRoot) || localFile == normalizedSourceRoot) {
            return@flatMap emptyList()
        }
        val relativePath = normalizedSourceRoot.relativize(localFile)
        val remotePath = URI(
            null,
            null,
            "/${relativePath.toString().replace(java.io.File.separatorChar, '/')}",
            null,
        ).rawPath
        val remoteQuery = uri.rawQuery?.takeIf(String::isNotEmpty)?.let { "?$it" }
        val localDirectory = relativePath.parent?.let(normalizedSourceRoot::resolve)?.normalize()
        val remoteDirectory = remotePath.substringBeforeLast('/')
        listOfNotNull(
            remoteQuery?.let { RemoteUrlMappingBean(localFile.toString(), "$remoteOrigin$remotePath$it") },
            RemoteUrlMappingBean(localFile.toString(), "$remoteOrigin$remotePath"),
            localDirectory?.let { RemoteUrlMappingBean(it.toString(), "$remoteOrigin$remoteDirectory/") },
        )
    }
    val relativeSourcePath = uri.path
        ?.removePrefix("/")
        ?.takeIf(String::isNotEmpty)
        ?.let(Path::of)
    val sourceFileMapping = relativeSourcePath
        ?.let(normalizedSourceRoot::resolve)
        ?.normalize()
        ?.takeIf { it.startsWith(normalizedSourceRoot) }
        ?.let { localFile ->
            RemoteUrlMappingBean(localFile.toString(), "$remoteOrigin${uri.rawPath}")
        }
    val sourceDirectoryMapping = relativeSourcePath
        ?.parent
        ?.let(normalizedSourceRoot::resolve)
        ?.normalize()
        ?.takeIf { it.startsWith(normalizedSourceRoot) }
        ?.let { localDirectory ->
            val remoteDirectory = uri.rawPath.substringBeforeLast('/', "")
            RemoteUrlMappingBean(localDirectory.toString(), "$remoteOrigin$remoteDirectory/")
        }
    val rootMapping = RemoteUrlMappingBean(normalizedSourceRoot.toString(), remoteOrigin)
    return (selectedFileMappings + listOfNotNull(sourceFileMapping, sourceDirectoryMapping, rootMapping))
        .distinctBy { it.localFilePath to it.remoteUrl }
}

internal fun applyWtrIdeBrowserSourceMappings(
    configuration: JavaScriptDebugConfiguration,
    url: String,
    sourceRoot: Path,
    sourceFiles: List<Path> = emptyList(),
) {
    configuration.mappings = wtrIdeBrowserSourceMappings(url, sourceRoot, sourceFiles)
}