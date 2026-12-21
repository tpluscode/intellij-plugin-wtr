package com.github.tpluscode.wtr

import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationType
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RunConfigurationOptions
import com.intellij.openapi.project.Project
import javax.swing.Icon

class WtrConfigurationType : ConfigurationType {
    private val factory = WtrConfigurationFactory(this)

    override fun getDisplayName(): String = "Web Test Runner"

    override fun getConfigurationTypeDescription(): String = "Run Web Test Runner tests"

    override fun getIcon(): Icon = WtrIcons.WTR

    override fun getId(): String = "WebTestRunner"

    override fun getConfigurationFactories(): Array<ConfigurationFactory> = arrayOf(factory)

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