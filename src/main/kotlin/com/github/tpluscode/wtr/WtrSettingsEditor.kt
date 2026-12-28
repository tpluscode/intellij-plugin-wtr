package com.github.tpluscode.wtr

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.TextBrowseFolderListener
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.util.ui.FormBuilder
import java.awt.BorderLayout
import java.awt.event.HierarchyEvent
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTextField
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.event.PopupMenuEvent
import javax.swing.event.PopupMenuListener

class WtrSettingsEditor(private val project: Project) : SettingsEditor<WtrRunConfiguration>() {
    private val nodeExecutable = JTextField()
    private val nodeOptions = JTextField()
    private val workingDirectory = TextFieldWithBrowseButton()
    internal val runnerScriptSelector = ComboBox<String>()
    private val refreshRunnerScripts = JButton("Refresh")
    private val runnerScriptPanel = JPanel(BorderLayout(4, 0)).apply {
        add(runnerScriptSelector, BorderLayout.CENTER)
        add(refreshRunnerScripts, BorderLayout.EAST)
    }
    private val configPath = TextFieldWithBrowseButton()
    private val files = JTextField()
    internal val groupSelector = ComboBox<String>(arrayOf(""))
    private val browserSelection = ComboBox(WtrBrowserSelection.entries.toTypedArray())
    private val watch = JCheckBox("Watch")
    private val updateSnapshots = JCheckBox("Update snapshots (--update-snapshots)")
    private val emulateBrowserFocus = JCheckBox("Emulate Chrome focus during Debug")
    private val additionalArguments = JTextField()
    private var runnerDiscoveryRequest = 0L
    private var resettingWorkingDirectory = false
    private var automaticallySelectedRunner: String? = null
    private var runnerScriptPathByDisplayValue = emptyMap<String, String>()
    private var groupDiscoveryRequest = 0L
    private var refreshingGroupPopup = false
    private var editorDisposed = false
    private var editorWasDisplayable = false
    internal var isProjectTrusted: () -> Boolean = { TrustedProjects.isProjectTrusted(project) }
    internal var projectBasePathResolver: () -> Path? = { project.basePath?.let(Path::of) }
    internal var runnerDiscovery: (Path, Path) -> List<Path> = WtrRunnerDiscovery::discover
    internal var nodeExecutableResolver: () -> String = {
        WtrNodeInterpreterReference.resolveLocalExecutable(nodeExecutable.text)
    }
    internal var groupLoader: (String, Path, Path?, String, Path?) -> List<String> = WtrGroupLoader::load

    init {
        runnerScriptSelector.isEditable = true
        workingDirectory.textField.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent) = refreshIfWorkingDirectoryChanged()

            override fun removeUpdate(event: DocumentEvent) = refreshIfWorkingDirectoryChanged()

            override fun changedUpdate(event: DocumentEvent) = refreshIfWorkingDirectoryChanged()
        })
        workingDirectory.addBrowseFolderListener(
            TextBrowseFolderListener(
                FileChooserDescriptorFactory.createSingleFolderDescriptor().withTitle("Select Working Directory"),
                project,
            ),
        )
        configPath.addBrowseFolderListener(
            TextBrowseFolderListener(
                FileChooserDescriptor(true, false, false, false, false, false).withTitle("Select WTR Config File"),
                project,
            ),
        )
        groupSelector.isEditable = true
        groupSelector.addHierarchyListener { event ->
            if ((event.changeFlags and HierarchyEvent.DISPLAYABILITY_CHANGED.toLong()) == 0L) return@addHierarchyListener
            if (groupSelector.isDisplayable) {
                editorWasDisplayable = true
            } else if (editorWasDisplayable) {
                editorDisposed = true
                groupDiscoveryRequest++
                runnerDiscoveryRequest++
            }
        }
        runnerScriptSelector.addPopupMenuListener(object : PopupMenuListener {
            override fun popupMenuWillBecomeVisible(event: PopupMenuEvent) = refreshRunnerScripts()

            override fun popupMenuWillBecomeInvisible(event: PopupMenuEvent) = Unit

            override fun popupMenuCanceled(event: PopupMenuEvent) = Unit
        })
        refreshRunnerScripts.addActionListener { refreshRunnerScripts() }
        groupSelector.addPopupMenuListener(object : PopupMenuListener {
            override fun popupMenuWillBecomeVisible(event: PopupMenuEvent) {
                if (!refreshingGroupPopup) refreshGroups()
            }

            override fun popupMenuWillBecomeInvisible(event: PopupMenuEvent) = Unit

            override fun popupMenuCanceled(event: PopupMenuEvent) = Unit
        })
    }

    override fun resetEditorFrom(configuration: WtrRunConfiguration) {
        editorDisposed = false
        groupDiscoveryRequest++
        val options = configuration.options
        nodeExecutable.text = options.nodeInterpreter
        nodeOptions.text = options.nodeOptions
        resettingWorkingDirectory = true
        try {
            workingDirectory.text = options.workingDirectory
        } finally {
            resettingWorkingDirectory = false
        }
        automaticallySelectedRunner = null
        val configuredRunner = options.runnerScript.takeUnless {
            it.isBlank() || it == WtrCommandLineBuilder.DEFAULT_RUNNER_PATH
        }.orEmpty()
        setRunnerScriptChoices(emptyList(), configuredRunner)
        refreshRunnerScripts()
        configPath.text = options.configPath
        files.text = options.files
        setGroupChoices(emptyList(), options.group)
        browserSelection.selectedItem = runCatching { WtrBrowserSelection.valueOf(options.browserSelection) }
            .getOrDefault(WtrBrowserSelection.INHERIT)
        watch.isSelected = options.watchEnabled
        updateSnapshots.isSelected = options.updateSnapshots
        emulateBrowserFocus.isSelected = options.emulateBrowserFocus
        additionalArguments.text = options.additionalArguments
    }

    override fun applyEditorTo(configuration: WtrRunConfiguration) {
        val options = configuration.options
        options.nodeInterpreter = nodeExecutable.text
        options.nodeOptions = nodeOptions.text
        options.workingDirectory = workingDirectory.text
        options.runnerScript = runnerScriptValue()
        options.configPath = configPath.text
        options.files = files.text
        options.group = groupSelector.editor.item?.toString().orEmpty()
        options.browserSelection = (browserSelection.selectedItem as WtrBrowserSelection).name
        options.watchEnabled = watch.isSelected
        options.updateSnapshots = updateSnapshots.isSelected
        options.emulateBrowserFocus = emulateBrowserFocus.isSelected
        options.additionalArguments = additionalArguments.text
    }

    override fun createEditor(): JComponent = FormBuilder.createFormBuilder()
        .addLabeledComponent("Node.js executable:", nodeExecutable)
        .addLabeledComponent("NODE_OPTIONS:", nodeOptions)
        .addLabeledComponent("Working directory:", workingDirectory)
        .addLabeledComponent("WTR entry script:", runnerScriptPanel)
        .addLabeledComponent("WTR config (optional):", configPath)
        .addLabeledComponent("Test files or globs:", files)
        .addLabeledComponent("Test group:", groupSelector)
        .addLabeledComponent("Browser:", browserSelection)
        .addComponent(watch)
        .addComponent(updateSnapshots)
        .apply {
            if (WtrOptionalFeatures.EP_NAME.extensionList.any(WtrOptionalFeatures::supportsBrowserDebug)) {
                addComponent(emulateBrowserFocus)
            }
        }
        .addLabeledComponent("Additional arguments:", additionalArguments)
        .panel

    private fun refreshGroups() {
        if (editorDisposed || project.isDisposed) return
        if (!isProjectTrusted()) {
            groupSelector.toolTipText = "Loading groups evaluates the WTR config and is disabled for untrusted projects."
            return
        }
        groupSelector.toolTipText = null
        val projectBase = projectBasePathResolver()
        if (projectBase == null) {
            reportGroupLoadFailure("The project has no base directory.")
            return
        }
        val workingDirectoryPath = runCatching {
            val configured = workingDirectory.text.trim()
            val path = if (configured.isBlank()) projectBase else Path.of(configured).let {
                if (it.isAbsolute) it else projectBase.resolve(it)
            }
            path.toAbsolutePath().normalize().also {
                require(Files.isDirectory(it)) { "Working directory does not exist: $it" }
            }
        }.getOrElse {
            reportGroupLoadFailure(it.message ?: "Invalid working directory.")
            return
        }
        val config = runCatching {
            WtrConfigDiscovery.findConfig(
                workingDirectoryPath,
                configPath.text.trim(),
                "Multiple web-test-runner.config files were found. Set the config field explicitly.",
            )
        }.getOrElse {
            reportGroupLoadFailure(it.message ?: "Unable to discover WTR config.")
            return
        }
        val nodeExecutable = runCatching(nodeExecutableResolver).getOrElse {
            reportGroupLoadFailure(it.message ?: "Unable to resolve Node.js.")
            return
        }
        val runnerPath = if (config == null) {
            null
        } else {
            runCatching {
                WtrRunnerDiscovery.resolve(projectBase, workingDirectoryPath, runnerScriptValue())
            }.getOrNull()
        }
        val nodeOptionsValue = nodeOptions.text
        val request = ++groupDiscoveryRequest
        val requestState = groupDiscoveryState()
        val modalityState = ModalityState.current()
        CompletableFuture.supplyAsync {
            check(isProjectTrusted()) {
                "Group loading was canceled because the project is no longer trusted."
            }
            groupLoader(nodeExecutable, workingDirectoryPath, config, nodeOptionsValue, runnerPath)
        }.whenComplete { names, failure ->
            ApplicationManager.getApplication().invokeLater({
                if (!isCurrentGroupRequest(request, requestState)) {
                    if (isCurrentGroupRequestExceptRunnerChange(request, requestState)) refreshGroups()
                    return@invokeLater
                }
                if (failure != null) {
                    val cause = failure.cause ?: failure
                    reportGroupLoadFailure(cause.message ?: "Unable to load WTR groups.")
                } else {
                    setGroupChoices(names, groupSelector.editor.item?.toString().orEmpty())
                    refreshVisibleGroupPopup()
                }
            }, modalityState)
        }
    }

    private fun groupDiscoveryState(): List<String> = listOf(
        workingDirectory.text.trim(),
        configPath.text.trim(),
        nodeExecutable.text,
        nodeOptions.text,
        runnerScriptValue(),
    )

    private fun isCurrentGroupRequest(request: Long, state: List<String>): Boolean =
        !editorDisposed && !project.isDisposed && isProjectTrusted() &&
            request == groupDiscoveryRequest && state == groupDiscoveryState()

    private fun isCurrentGroupRequestExceptRunnerChange(request: Long, state: List<String>): Boolean {
        val currentState = groupDiscoveryState()
        return !editorDisposed && !project.isDisposed && isProjectTrusted() &&
            request == groupDiscoveryRequest && state.dropLast(1) == currentState.dropLast(1) &&
            state.lastOrNull() != currentState.lastOrNull()
    }

    private fun reportGroupLoadFailure(message: String) {
        if (project.isDisposed) return
        NotificationGroupManager.getInstance()
            .getNotificationGroup(GROUP_NOTIFICATION_ID)
            .createNotification("Unable to load WTR groups", message, NotificationType.WARNING)
            .notify(project)
    }

    private fun setGroupChoices(names: List<String>, selected: String) {
        val model = DefaultComboBoxModel<String>()
        model.addElement("")
        names.forEach(model::addElement)
        if (selected.isNotBlank() && selected !in names) model.addElement(selected)
        groupSelector.model = model
        groupSelector.selectedItem = selected
        groupSelector.editor.item = selected
    }

    private fun refreshVisibleGroupPopup() {
        if (!groupSelector.isPopupVisible) return
        refreshingGroupPopup = true
        try {
            groupSelector.hidePopup()
            groupSelector.showPopup()
        } finally {
            refreshingGroupPopup = false
        }
    }

    private fun refreshRunnerScripts() {
        val projectBase = projectBasePathResolver() ?: return
        val directoryText = workingDirectory.text.trim()
        val workingDirectoryPath = runCatching {
            val configured = directoryText.takeIf(String::isNotEmpty)?.let(Path::of)
            (configured?.let { if (it.isAbsolute) it else projectBase.resolve(it) } ?: projectBase)
                .toAbsolutePath()
                .normalize()
                .takeIf(Files::isDirectory)
        }.getOrNull() ?: return
        val request = ++runnerDiscoveryRequest
        val modalityState = ModalityState.current()
        CompletableFuture.supplyAsync {
            runnerDiscovery(projectBase, workingDirectoryPath)
        }.whenComplete { candidates, failure ->
            ApplicationManager.getApplication().invokeLater({
                if (editorDisposed || project.isDisposed || request != runnerDiscoveryRequest || workingDirectory.text.trim() != directoryText) {
                    return@invokeLater
                }
                if (failure == null) {
                    val current = runnerScriptValue()
                    val selected = current.takeUnless { it.isBlank() || it == automaticallySelectedRunner }.orEmpty()
                    setRunnerScriptChoices(candidates, selected)
                }
            }, modalityState)
        }
    }

    internal fun setRunnerScriptChoices(candidates: List<Path>, selected: String) {
        val model = DefaultComboBoxModel<String>()
        val projectBase = projectBasePathResolver()?.toAbsolutePath()?.normalize()
        val pathsByDisplayValue = linkedMapOf<String, String>()
        candidates.map { it.toAbsolutePath().normalize() }.distinct().forEach { path ->
            pathsByDisplayValue[runnerScriptDisplayValue(path, projectBase)] = path.toString()
        }
        val configuredSelection = selected.takeUnless {
            it.isBlank() || it == WtrCommandLineBuilder.DEFAULT_RUNNER_PATH
        }.orEmpty()
        val selectedPath = configuredSelection.takeIf(String::isNotBlank)?.let { value ->
            runCatching { Path.of(value).takeIf(Path::isAbsolute)?.toAbsolutePath()?.normalize() }.getOrNull()
        }
        val selectedDisplayValue = selectedPath?.let { path ->
            runnerScriptDisplayValue(path, projectBase).also { displayValue ->
                pathsByDisplayValue.putIfAbsent(displayValue, path.toString())
            }
        } ?: configuredSelection
        val selectedValue = selectedDisplayValue.ifBlank { pathsByDisplayValue.keys.firstOrNull().orEmpty() }
        pathsByDisplayValue.keys.forEach(model::addElement)
        if (selectedValue.isNotEmpty() && selectedValue !in (0 until model.size).map(model::getElementAt)) {
            model.addElement(selectedValue)
        }
        runnerScriptPathByDisplayValue = pathsByDisplayValue
        runnerScriptSelector.model = model
        runnerScriptSelector.editor.item = selectedValue
        runnerScriptSelector.selectedItem = selectedValue.takeIf(String::isNotEmpty)
        automaticallySelectedRunner = selectedValue.takeIf {
            configuredSelection.isBlank() && it in pathsByDisplayValue
        }?.let(pathsByDisplayValue::get)
    }

    private fun runnerScriptDisplayValue(path: Path, projectBase: Path?): String {
        val normalized = path.toAbsolutePath().normalize()
        val base = projectBase ?: return normalized.toString()
        return if (normalized.startsWith(base)) base.relativize(normalized).toString() else normalized.toString()
    }

    private fun runnerScriptValue(): String {
        val displayValue = runnerScriptSelector.editor.item?.toString().orEmpty()
        return runnerScriptPathByDisplayValue[displayValue]
            ?: displayValue.takeUnless { it == WtrCommandLineBuilder.DEFAULT_RUNNER_PATH }
            .orEmpty()
    }

    private fun refreshIfWorkingDirectoryChanged() {
        if (!resettingWorkingDirectory) refreshRunnerScripts()
    }

    private companion object {
        const val GROUP_NOTIFICATION_ID = "Web Test Runner Groups"
    }
}