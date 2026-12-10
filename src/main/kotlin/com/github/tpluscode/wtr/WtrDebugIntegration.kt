package com.github.tpluscode.wtr

import com.intellij.execution.process.ProcessHandler
import com.intellij.openapi.project.Project
import java.nio.file.Path

class WtrDebugIntegration : WtrOptionalFeatures {
    override fun supportsBrowserDebug(): Boolean = true

    override fun startBrowserDebugSession(
        project: Project,
        processHandler: ProcessHandler,
        token: String,
        readyDirectory: Path,
        sourceRootFile: Path,
        sourceFiles: List<Path>,
        emulateBrowserFocus: Boolean,
    ) {
        WtrIdeBrowserDebugSession(
            project,
            processHandler,
            token,
            readyDirectory,
            sourceRootFile,
            sourceFiles,
            emulateBrowserFocus,
        )
    }
}