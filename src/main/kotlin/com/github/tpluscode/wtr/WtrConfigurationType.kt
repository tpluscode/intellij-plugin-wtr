package com.github.tpluscode.wtr

import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationType
import com.intellij.execution.configurations.ConfigurationTypeBase
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RunConfigurationOptions
import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.NotNullLazyValue

class WtrConfigurationType : ConfigurationTypeBase(
    ID,
    "Web Test Runner",
    "Run Web Test Runner tests",
    NotNullLazyValue.createValue { AllIcons.Nodes.Console },
) {
    init {
        addFactory(WtrConfigurationFactory(this))
    }

    companion object {
        const val ID = "WebTestRunner"
    }
}

class WtrConfigurationFactory(type: ConfigurationType) : ConfigurationFactory(type) {
    override fun getId(): String = WtrConfigurationType.ID

    override fun createTemplateConfiguration(project: Project): RunConfiguration =
        WtrRunConfiguration(project, this, "Web Test Runner")

    override fun getOptionsClass(): Class<out RunConfigurationOptions> = WtrOptions::class.java
}