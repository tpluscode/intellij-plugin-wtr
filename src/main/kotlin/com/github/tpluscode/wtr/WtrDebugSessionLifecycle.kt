package com.github.tpluscode.wtr

import java.util.ArrayDeque
import java.util.Collections
import java.util.IdentityHashMap

internal data class WtrDebugProcessStart(
    val accepted: Boolean,
    val shouldLaunchNext: Boolean,
)

internal data class WtrDebugStartupFailure<Process>(
    val processes: List<Process>,
    val shouldLaunchNext: Boolean,
)

internal class WtrDebugSessionLifecycle<Configuration : Any, Process : Any, Target : Any> {
    private val lock = Any()
    private val configurations = Collections.newSetFromMap(IdentityHashMap<Configuration, Boolean>())
    private val processes = IdentityHashMap<Configuration, Process>()
    private val pendingTargets = ArrayDeque<Target>()
    private var startupInProgress = false
    private var startingConfiguration: Configuration? = null
    private var disposed = false

    val isDisposed: Boolean
        get() = synchronized(lock) { disposed }

    val isSettled: Boolean
        get() = synchronized(lock) { disposed && configurations.isEmpty() && !startupInProgress }

    fun enqueueTargets(targets: Collection<Target>) {
        synchronized(lock) {
            if (!disposed) pendingTargets.addAll(targets)
        }
    }

    fun nextTarget(): Target? = synchronized(lock) {
        if (disposed || startupInProgress || pendingTargets.isEmpty()) return@synchronized null
        startupInProgress = true
        pendingTargets.removeFirst()
    }

    fun registerConfiguration(configuration: Configuration): Boolean = synchronized(lock) {
        if (disposed || !startupInProgress || startingConfiguration != null) return@synchronized false
        if (!configurations.add(configuration)) return@synchronized false
        startingConfiguration = configuration
        true
    }

    fun ownsConfiguration(configuration: Configuration): Boolean = synchronized(lock) {
        configuration in configurations
    }

    fun processStarted(configuration: Configuration, process: Process): WtrDebugProcessStart = synchronized(lock) {
        if (configuration !in configurations) return@synchronized WtrDebugProcessStart(false, false)
        if (disposed) {
            configurations.remove(configuration)
            if (startingConfiguration === configuration) {
                startingConfiguration = null
                startupInProgress = false
            }
            return@synchronized WtrDebugProcessStart(false, false)
        }
        processes[configuration] = process
        val shouldLaunchNext = startingConfiguration === configuration
        if (shouldLaunchNext) {
            startingConfiguration = null
            startupInProgress = false
        }
        WtrDebugProcessStart(true, shouldLaunchNext)
    }

    fun processTerminated(configuration: Configuration, process: Process) {
        synchronized(lock) {
            if (processes[configuration] === process) {
                processes.remove(configuration)
                configurations.remove(configuration)
            }
        }
    }

    fun processStopping(process: Process): Boolean = synchronized(lock) {
        val configuration = processes.entries.firstOrNull { it.value === process }?.key ?: return@synchronized false
        processes.remove(configuration)
        configurations.remove(configuration)
        true
    }

    fun failedToStart(configuration: Configuration): WtrDebugStartupFailure<Process> = synchronized(lock) {
        if (configuration !in configurations) return@synchronized WtrDebugStartupFailure(emptyList(), false)
        configurations.remove(configuration)
        val shouldLaunchNext = startingConfiguration === configuration && !disposed
        if (startingConfiguration === configuration) {
            startingConfiguration = null
            startupInProgress = false
        }
        WtrDebugStartupFailure(listOfNotNull(processes.remove(configuration)), shouldLaunchNext)
    }

    fun launchFailedBeforeConfiguration(): Boolean = synchronized(lock) {
        if (disposed || !startupInProgress || startingConfiguration != null) return@synchronized false
        startupInProgress = false
        true
    }

    fun dispose(): List<Process>? = synchronized(lock) {
        if (disposed) return@synchronized null
        disposed = true
        pendingTargets.clear()
        if (startingConfiguration == null) startupInProgress = false
        val activeProcesses = processes.values.toList()
        processes.keys.forEach(configurations::remove)
        processes.clear()
        activeProcesses
    }
}

internal class WtrIdeBrowserSessionProcessRegistry<Process : Any> {
    private val lock = Any()
    private val processes = mutableMapOf<String, Process>()
    private val stoppedSessions = mutableSetOf<String>()
    private var disposed = false

    fun register(sessionId: String, process: Process): Boolean = synchronized(lock) {
        if (disposed || sessionId in stoppedSessions || sessionId in processes) return@synchronized false
        processes[sessionId] = process
        true
    }

    fun isActive(sessionId: String, process: Process): Boolean = synchronized(lock) {
        processes[sessionId] === process
    }

    fun stopSession(sessionId: String): Process? = synchronized(lock) {
        stoppedSessions.add(sessionId)
        processes.remove(sessionId)
    }

    fun processTerminated(sessionId: String, process: Process) {
        synchronized(lock) {
            if (processes[sessionId] === process) processes.remove(sessionId)
            stoppedSessions.add(sessionId)
        }
    }

    fun dispose() {
        synchronized(lock) {
            disposed = true
            stoppedSessions.addAll(processes.keys)
            processes.clear()
        }
    }
}