package com.github.tpluscode.wtr

import com.intellij.execution.configurations.RunConfigurationOptions
import com.intellij.openapi.components.StoredProperty

enum class WtrWatchMode(private val label: String, val override: Boolean?) {
    INHERIT("Use WTR configuration", null),
    ON("Enable watch", true),
    OFF("Disable watch", false);

    override fun toString(): String = label
}

class WtrOptions : RunConfigurationOptions() {
    private val nodeInterpreterProperty: StoredProperty<String?> = string("node").provideDelegate(this, "nodeInterpreter")
    private val nodeOptionsProperty: StoredProperty<String?> = string("").provideDelegate(this, "nodeOptions")
    private val workingDirectoryProperty: StoredProperty<String?> = string("").provideDelegate(this, "workingDirectory")
    private val runnerScriptProperty: StoredProperty<String?> =
        string(WtrCommandLineBuilder.DEFAULT_RUNNER_PATH).provideDelegate(this, "runnerScript")
    private val configPathProperty: StoredProperty<String?> = string("").provideDelegate(this, "configPath")
    private val filesProperty: StoredProperty<String?> = string("").provideDelegate(this, "files")
    private val mochaTestFileProperty: StoredProperty<String?> = string("").provideDelegate(this, "mochaTestFile")
    private val mochaGrepProperty: StoredProperty<String?> = string("").provideDelegate(this, "mochaGrep")
    private val groupProperty: StoredProperty<String?> = string("").provideDelegate(this, "group")
    private val browserSelectionProperty: StoredProperty<String?> =
        string(WtrBrowserSelection.INHERIT.name).provideDelegate(this, "browserSelection")
    private val watchModeProperty: StoredProperty<String?> =
        string(WtrWatchMode.INHERIT.name).provideDelegate(this, "watchMode")
    private val updateSnapshotsProperty: StoredProperty<Boolean> = property(false).provideDelegate(this, "updateSnapshots")
    private val emulateBrowserFocusProperty: StoredProperty<Boolean> = property(false).provideDelegate(this, "emulateBrowserFocus")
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

    var mochaTestFile: String
        get() = mochaTestFileProperty.getValue(this).orEmpty()
        set(value) = mochaTestFileProperty.setValue(this, value)

    var mochaGrep: String
        get() = mochaGrepProperty.getValue(this).orEmpty()
        set(value) = mochaGrepProperty.setValue(this, value)

    var group: String
        get() = groupProperty.getValue(this).orEmpty()
        set(value) = groupProperty.setValue(this, value)

    var browserSelection: String
        get() = browserSelectionProperty.getValue(this) ?: WtrBrowserSelection.INHERIT.name
        set(value) = browserSelectionProperty.setValue(this, value)

    var watchMode: String
        get() = watchModeProperty.getValue(this) ?: WtrWatchMode.INHERIT.name
        set(value) = watchModeProperty.setValue(this, value)

    var watchEnabled: Boolean
        get() = runCatching { WtrWatchMode.valueOf(watchMode).override == true }.getOrDefault(false)
        set(value) {
            watchMode = if (value) WtrWatchMode.ON.name else WtrWatchMode.OFF.name
        }

    var updateSnapshots: Boolean
        get() = updateSnapshotsProperty.getValue(this)
        set(value) = updateSnapshotsProperty.setValue(this, value)

    var emulateBrowserFocus: Boolean
        get() = emulateBrowserFocusProperty.getValue(this)
        set(value) = emulateBrowserFocusProperty.setValue(this, value)

    var additionalArguments: String
        get() = additionalArgumentsProperty.getValue(this).orEmpty()
        set(value) = additionalArgumentsProperty.setValue(this, value)
}