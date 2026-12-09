package com.github.tpluscode.wtr

import com.intellij.coverage.BaseCoverageSuite
import com.intellij.coverage.CoverageAnnotator
import com.intellij.coverage.CoverageDataManager
import com.intellij.coverage.CoverageEngine
import com.intellij.coverage.CoverageFileProvider
import com.intellij.coverage.CoverageLoadErrorReporter
import com.intellij.coverage.CoverageLoadingResult
import com.intellij.coverage.CoverageRunner
import com.intellij.coverage.CoverageSuite
import com.intellij.coverage.view.CoverageViewExtension
import com.intellij.execution.configurations.RunConfigurationBase
import com.intellij.execution.configurations.coverage.CoverageEnabledConfiguration
import com.intellij.javascript.testing.coverage.CoverageProjectDataLoader
import com.intellij.javascript.testing.coverage.jest.JestCoverageEngine
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.openapi.application.PathManager
import java.nio.file.Files
import java.nio.file.Path
import java.nio.charset.StandardCharsets
import java.util.UUID

class WtrCoverageEngine : CoverageEngine() {
    private val javascriptEngine by lazy { JestCoverageEngine() }

    override fun getPresentableText(): String = "Web Test Runner"

    override fun isApplicableTo(configuration: RunConfigurationBase<*>): Boolean = configuration is WtrRunConfiguration

    @Suppress("DEPRECATION")
    override fun createCoverageEnabledConfiguration(configuration: RunConfigurationBase<*>): CoverageEnabledConfiguration =
        object : CoverageEnabledConfiguration(
            configuration,
            CoverageRunner.EP_NAME.extensionList.first { it.acceptsCoverageEngine(this) },
        ) {}

    override fun createEmptyCoverageSuite(runner: CoverageRunner): CoverageSuite = EmptyWtrCoverageSuite(this)

    override fun createCoverageSuite(
        name: String,
        project: Project,
        runner: CoverageRunner,
        fileProvider: CoverageFileProvider,
        timestamp: Long,
    ): CoverageSuite = WtrCoverageSuite(name, project, runner, fileProvider, timestamp, this)

    override fun getCoverageAnnotator(project: Project): CoverageAnnotator = javascriptEngine.getCoverageAnnotator(project)

    override fun coverageEditorHighlightingApplicableTo(file: PsiFile): Boolean =
        javascriptEngine.coverageEditorHighlightingApplicableTo(file)

    override fun getQualifiedNames(file: PsiFile): Set<String> = javascriptEngine.getQualifiedNames(file)

    override fun getQualifiedName(outputFile: Path, sourceFile: PsiFile): String? =
        javascriptEngine.getQualifiedNames(sourceFile).firstOrNull()

    override fun coverageProjectViewStatisticsApplicableTo(file: VirtualFile): Boolean =
        javascriptEngine.coverageProjectViewStatisticsApplicableTo(file)

    @Suppress("OVERRIDE_DEPRECATION")
    override fun collectSrcLinesForUntouchedFile(file: java.io.File, suites: com.intellij.coverage.CoverageSuitesBundle): List<Int> =
        javascriptEngine.collectSrcLinesForUntouchedFile(file, suites).orEmpty()

    override fun createCoverageViewExtension(project: Project, suitesBundle: com.intellij.coverage.CoverageSuitesBundle): CoverageViewExtension =
        javascriptEngine.createCoverageViewExtension(project, suitesBundle)

    private class WtrCoverageSuite(
        name: String,
        project: Project,
        runner: CoverageRunner,
        fileProvider: CoverageFileProvider,
        timestamp: Long,
        private val engine: CoverageEngine,
    ) : BaseCoverageSuite(name, project, runner, fileProvider, timestamp) {
        override fun getCoverageEngine(): CoverageEngine = engine
    }

    private class EmptyWtrCoverageSuite(private val engine: CoverageEngine) : BaseCoverageSuite() {
        override fun getCoverageEngine(): CoverageEngine = engine
    }
}

class WtrLcovCoverageRunner : CoverageRunner() {
    override fun getPresentableName(): String = "WTR LCOV"

    override fun getId(): String = "wtr-lcov"

    override fun getDataFileExtension(): String = "info"

    override fun acceptsCoverageEngine(engine: CoverageEngine): Boolean = engine is WtrCoverageEngine

    override fun loadCoverageData(
        file: Path,
        suite: CoverageSuite?,
        errorReporter: CoverageLoadErrorReporter,
    ): CoverageLoadingResult {
        val projectRoot = suite?.project?.basePath?.let(Path::of) ?: file.parent
        return CoverageProjectDataLoader.readProjectData(file, projectRoot, null, errorReporter)
    }
}

internal object WtrCoverageIntegration {
    private const val NOTIFICATION_GROUP = "Web Test Runner Coverage"

    fun importReport(project: Project, reportPath: Path, sourceRoot: Path, expected: Boolean) {
        if (project.isDisposed) return
        if (!Files.isRegularFile(reportPath) || runCatching { Files.size(reportPath) == 0L }.getOrDefault(true)) {
            if (expected) notify(project, "WTR did not produce LCOV coverage data. Check WTR coverage settings and use Chromium or project instrumentation.")
            return
        }

        val coverageRunner = CoverageRunner.EP_NAME.extensionList.filterIsInstance<WtrLcovCoverageRunner>().firstOrNull()
        if (coverageRunner == null) {
            notify(project, "The IDE's WTR LCOV coverage loader is unavailable. Reinstall or update the plugin.")
            return
        }

        val durableReport = PathManager.getSystemDir()
            .resolve("wtr-coverage")
            .resolve(project.locationHash)
            .resolve(UUID.randomUUID().toString())
            .resolve("lcov.info")
        try {
            Files.createDirectories(durableReport.parent)
            rewriteSourcePaths(reportPath, durableReport, sourceRoot)
            ApplicationManager.getApplication().invokeLater {
                if (project.isDisposed) return@invokeLater
                runCatching {
                    val coverageDataManager = CoverageDataManager.getInstance(project)
                    val suite = coverageDataManager.addExternalCoverageSuite(durableReport, coverageRunner)
                    coverageDataManager.coverageGathered(suite)
                }.onFailure { error ->
                    notify(project, "Unable to load WTR LCOV coverage: ${error.message ?: error.javaClass.simpleName}")
                }
            }
        } catch (error: Exception) {
            notify(project, "Unable to preserve WTR LCOV coverage data: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    internal fun rewriteSourcePaths(reportPath: Path, destination: Path, sourceRoot: Path) {
        Files.newBufferedReader(reportPath, StandardCharsets.UTF_8).use { reader ->
            Files.newBufferedWriter(destination, StandardCharsets.UTF_8).use { writer ->
                reader.forEachLine { line ->
                    val normalizedLine = if (line.startsWith("SF:")) {
                        val sourcePath = Path.of(line.removePrefix("SF:"))
                        val absolutePath = if (sourcePath.isAbsolute) sourcePath else sourceRoot.resolve(sourcePath).normalize()
                        "SF:$absolutePath"
                    } else {
                        line
                    }
                    writer.appendLine(normalizedLine)
                }
            }
        }
    }

    private fun notify(project: Project, message: String) {
        if (project.isDisposed) return
        ApplicationManager.getApplication().invokeLater {
            if (!project.isDisposed) {
                NotificationGroupManager.getInstance()
                    .getNotificationGroup(NOTIFICATION_GROUP)
                    .createNotification("Web Test Runner coverage", message, NotificationType.WARNING)
                    .notify(project)
            }
        }
    }
}