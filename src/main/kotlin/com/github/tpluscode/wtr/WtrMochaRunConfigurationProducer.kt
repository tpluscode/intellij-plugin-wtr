package com.github.tpluscode.wtr

import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.LazyRunConfigurationProducer
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.lang.javascript.psi.JSCallExpression
import com.intellij.openapi.util.Ref
import com.intellij.openapi.util.io.FileUtil
import com.intellij.psi.PsiElement
import java.nio.file.Path

class WtrMochaRunConfigurationProducer : LazyRunConfigurationProducer<WtrRunConfiguration>() {
    override fun getConfigurationFactory(): ConfigurationFactory =
        ConfigurationTypeUtil.findConfigurationType(WtrConfigurationType::class.java)
            .configurationFactories
            .single()

    override fun setupConfigurationFromContext(
        configuration: WtrRunConfiguration,
        context: ConfigurationContext,
        sourceElement: Ref<PsiElement>,
    ): Boolean = configureFromElement(configuration, sourceElement.get())

    override fun isConfigurationFromContext(
        configuration: WtrRunConfiguration,
        context: ConfigurationContext,
    ): Boolean = isConfigurationForElement(configuration, context.psiLocation)

    internal fun isConfigurationForElement(configuration: WtrRunConfiguration, element: PsiElement?): Boolean {
        val target = targetFor(configuration, element) ?: return false
        return configuration.options.files == target.file && configuration.options.mochaTestFile == target.file
    }

    internal fun configureFromElement(configuration: WtrRunConfiguration, element: PsiElement?): Boolean {
        val target = targetFor(configuration, element) ?: return false
        configuration.options.files = target.file
        configuration.options.mochaTestFile = target.file
        configuration.options.mochaGrep = ""
        configuration.setName(target.file)
        return true
    }

    private fun targetFor(configuration: WtrRunConfiguration, element: PsiElement?): Target? {
        val declaration = generateSequence(element) { it.parent }
            .filterIsInstance<JSCallExpression>()
            .firstOrNull { WtrMochaTestSelector.fromDeclaration(it) != null }
            ?: return null
        val selection = WtrMochaTestSelector.fromDeclaration(declaration) ?: return null
        val virtualFile = declaration.containingFile?.virtualFile ?: return null
        val projectBasePath = configuration.project.basePath ?: return null
        val basePath = Path.of(projectBasePath).toAbsolutePath().normalize()
        val configuredWorkingDirectory = configuration.options.workingDirectory
            .takeIf(String::isNotBlank)
            ?.let(Path::of)
        val workingDirectory = configuredWorkingDirectory?.let { path ->
            (if (path.isAbsolute) path else basePath.resolve(path)).toAbsolutePath().normalize()
        } ?: basePath
        val testFile = Path.of(virtualFile.path).toAbsolutePath().normalize()
        if (!testFile.startsWith(workingDirectory)) return null

        val relativeFile = workingDirectory.relativize(testFile).toString()
            .let(FileUtil::toSystemIndependentName)
        if (relativeFile.any { it in "*?[]{}!()" }) return null
        return Target(relativeFile, selection)
    }

    private data class Target(val file: String, val selection: WtrMochaTestSelection)
}