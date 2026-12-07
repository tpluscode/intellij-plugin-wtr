package com.github.tpluscode.wtr

import com.intellij.execution.configurations.RunConfigurationOptions
import com.intellij.openapi.components.StoredProperty

class WtrOptions : RunConfigurationOptions() {
    private val nodeInterpreterProperty: StoredProperty<String?> = string("node").provideDelegate(this, "nodeInterpreter")
    private val nodeOptionsProperty: StoredProperty<String?> = string("").provideDelegate(this, "nodeOptions")
    private val workingDirectoryProperty: StoredProperty<String?> = string("").provideDelegate(this, "workingDirectory")
    private val runnerScriptProperty: StoredProperty<String?> =
        string(WtrCommandLineBuilder.DEFAULT_RUNNER_PATH).provideDelegate(this, "runnerScript")
    private val configPathProperty: StoredProperty<String?> = string("").provideDelegate(this, "configPath")
    private val filesProperty: StoredProperty<String?> = string("").provideDelegate(this, "files")
    private val groupProperty: StoredProperty<String?> = string("").provideDelegate(this, "group")
    private val browserSelectionProperty: StoredProperty<String?> =
        string(WtrBrowserSelection.INHERIT.name).provideDelegate(this, "browserSelection")
    private val updateSnapshotsProperty: StoredProperty<Boolean> = property(false).provideDelegate(this, "updateSnapshots")
    private val additionalArgumentsProperty: StoredProperty<String?> = string("").provideDelegate(this, "additionalArguments")

    var nodeInterpreter: String
        get() = nodeInterpreterProperty.getValue(this) ?: "node"
        set(value) = nodeInterpreterProperty.setValue(this, value)

    var nodeOptions: String
        get() = nodeOptionsProperty.getValue(this).orEmpty()
        set(value) = nodeOptionsProperty.setValue(this, value)

    var workingDirectory: String
        get() = workingDirectoryProperty.getValue(this).orEmpty()
        set(value) = workingDirectoryProperty.setValue(this, value)

    var runnerScript: String
        get() = runnerScriptProperty.getValue(this) ?: WtrCommandLineBuilder.DEFAULT_RUNNER_PATH
        set(value) = runnerScriptProperty.setValue(this, value)

    var configPath: String
        get() = configPathProperty.getValue(this).orEmpty()
        set(value) = configPathProperty.setValue(this, value)

    var files: String
        get() = filesProperty.getValue(this).orEmpty()
        set(value) = filesProperty.setValue(this, value)

    var group: String
        get() = groupProperty.getValue(this).orEmpty()
        set(value) = groupProperty.setValue(this, value)

    var browserSelection: String
        get() = browserSelectionProperty.getValue(this) ?: WtrBrowserSelection.INHERIT.name
        set(value) = browserSelectionProperty.setValue(this, value)

    var updateSnapshots: Boolean
        get() = updateSnapshotsProperty.getValue(this)
        set(value) = updateSnapshotsProperty.setValue(this, value)

    var additionalArguments: String
        get() = additionalArgumentsProperty.getValue(this).orEmpty()
        set(value) = additionalArgumentsProperty.setValue(this, value)
}