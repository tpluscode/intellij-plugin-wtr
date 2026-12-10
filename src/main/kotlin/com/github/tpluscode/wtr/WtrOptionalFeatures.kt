package com.github.tpluscode.wtr

import com.intellij.execution.process.ProcessHandler
import com.intellij.openapi.extensions.ExtensionPointName
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import java.nio.file.Path

interface WtrOptionalFeatures {
    fun isTopLevelDescribeInFile(contextElement: PsiElement?, expectedFile: Path): Boolean = false

    fun supportsBrowserDebug(): Boolean = false

    fun startBrowserDebugSession(
        project: Project,
        processHandler: ProcessHandler,
        token: String,
        readyDirectory: Path,
        sourceRootFile: Path,
        sourceFiles: List<Path>,
        emulateBrowserFocus: Boolean,
    ) = Unit

    fun isCoverageExecutor(executorId: String): Boolean = false

    fun importCoverageReport(project: Project, reportPath: Path, sourceRoot: Path, expected: Boolean) = Unit

    companion object {
        val EP_NAME: ExtensionPointName<WtrOptionalFeatures> =
            ExtensionPointName.create("pl.t-code.pl.intellij-plugin-wtr.optionalFeatures")
    }
}

internal const val WTR_DEBUG_EXECUTOR_ID = "Debug"