package com.github.tpluscode.wtr

import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.TextBrowseFolderListener
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.javascript.nodejs.interpreter.NodeJsInterpreterField
import com.intellij.util.ui.FormBuilder
import javax.swing.JComponent
import javax.swing.JCheckBox
import javax.swing.JTextField

class WtrSettingsEditor(private val project: Project) : SettingsEditor<WtrRunConfiguration>() {
    private val nodeInterpreter = NodeJsInterpreterField(project, true)
    private val nodeOptions = JTextField()
    private val workingDirectory = TextFieldWithBrowseButton()
    private val runnerScript = TextFieldWithBrowseButton()
    private val configPath = TextFieldWithBrowseButton()
    private val files = JTextField()
    private val group = JTextField()
    private val browserSelection = ComboBox(WtrBrowserSelection.entries.toTypedArray())
    private val watch = JCheckBox("Watch")
    private val updateSnapshots = JCheckBox("Update snapshots (--update-snapshots)")
    private val emulateBrowserFocus = JCheckBox("Emulate Chrome focus during Debug")
    private val additionalArguments = JTextField()

    init {
        workingDirectory.addBrowseFolderListener(
            TextBrowseFolderListener(
                FileChooserDescriptorFactory.createSingleFolderDescriptor().withTitle("Select Working Directory"),
                project,
            ),
        )
        runnerScript.addBrowseFolderListener(
            TextBrowseFolderListener(
                FileChooserDescriptor(true, false, false, false, false, false)
                    .withTitle("Select Web Test Runner Entry Script"),
                project,
            ),
        )
        configPath.addBrowseFolderListener(
            TextBrowseFolderListener(
                FileChooserDescriptor(true, false, false, false, false, false).withTitle("Select WTR Config File"),
                project,
            ),
        )
    }

    override fun resetEditorFrom(configuration: WtrRunConfiguration) {
        val options = configuration.options
        nodeInterpreter.setInterpreterRef(WtrNodeInterpreterReference.create(options.nodeInterpreter))
        nodeOptions.text = options.nodeOptions
        workingDirectory.text = options.workingDirectory
        runnerScript.text = options.runnerScript
        configPath.text = options.configPath
        files.text = options.files
        group.text = options.group
        browserSelection.selectedItem = runCatching { WtrBrowserSelection.valueOf(options.browserSelection) }
            .getOrDefault(WtrBrowserSelection.INHERIT)
        watch.isSelected = options.watchEnabled
        updateSnapshots.isSelected = options.updateSnapshots
        emulateBrowserFocus.isSelected = options.emulateBrowserFocus
        additionalArguments.text = options.additionalArguments
    }

    override fun applyEditorTo(configuration: WtrRunConfiguration) {
        val options = configuration.options
        options.nodeInterpreter = WtrNodeInterpreterReference.toStoredValue(nodeInterpreter.interpreterRef)
        options.nodeOptions = nodeOptions.text
        options.workingDirectory = workingDirectory.text
        options.runnerScript = runnerScript.text
        options.configPath = configPath.text
        options.files = files.text
        options.group = group.text
        options.browserSelection = (browserSelection.selectedItem as WtrBrowserSelection).name
        options.watchEnabled = watch.isSelected
        options.updateSnapshots = updateSnapshots.isSelected
        options.emulateBrowserFocus = emulateBrowserFocus.isSelected
        options.additionalArguments = additionalArguments.text
    }

    override fun createEditor(): JComponent = FormBuilder.createFormBuilder()
        .addLabeledComponent(NodeJsInterpreterField.getLabelTextForComponent(), nodeInterpreter)
        .addLabeledComponent("NODE_OPTIONS:", nodeOptions)
        .addLabeledComponent("Working directory:", workingDirectory)
        .addLabeledComponent("WTR entry script:", runnerScript)
        .addLabeledComponent("WTR config (optional):", configPath)
        .addLabeledComponent("Test files or globs:", files)
        .addLabeledComponent("Test group:", group)
        .addLabeledComponent("Browser:", browserSelection)
        .addComponent(watch)
        .addComponent(updateSnapshots)
        .addComponent(emulateBrowserFocus)
        .addLabeledComponent("Additional arguments:", additionalArguments)
        .panel
}