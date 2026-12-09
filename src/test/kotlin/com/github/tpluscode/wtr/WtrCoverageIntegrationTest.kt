package com.github.tpluscode.wtr

import com.intellij.coverage.CoverageDataManager
import com.intellij.coverage.CoverageEngine
import com.intellij.coverage.CoverageExecutor
import com.intellij.coverage.CoverageLineMarkerRenderer
import com.intellij.coverage.CoverageRunner
import com.intellij.coverage.CoverageSuitesBundle
import com.intellij.execution.runners.ProgramRunner
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.colors.CodeInsightColors
import com.intellij.openapi.editor.impl.DocumentMarkupModel
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.psi.PsiManager
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.nio.file.Files
import java.nio.file.Path

class WtrCoverageIntegrationTest : BasePlatformTestCase() {
    @Suppress("DEPRECATION")
    fun testRegistersWtrJavaScriptCoverageEngineAndLcovRunner() {
        val engine = CoverageEngine.EP_NAME.extensionList.filterIsInstance<WtrCoverageEngine>().single()
        val runner = CoverageRunner.EP_NAME.extensionList.filterIsInstance<WtrLcovCoverageRunner>().single()

        val configuration = WtrConfigurationFactory(WtrConfigurationType())
            .createTemplateConfiguration(project) as WtrRunConfiguration
        assertTrue(engine.isApplicableTo(configuration))
        assertTrue(runner.acceptsCoverageEngine(engine))
        assertNotNull("Run with Coverage must have an available program runner", ProgramRunner.getRunner(CoverageExecutor.EXECUTOR_ID, configuration))
        assertNotNull("Debug must have an available program runner", ProgramRunner.getRunner(WTR_DEBUG_EXECUTOR_ID, configuration))
        assertEquals("info", runner.dataFileExtension)
        val ideCoverage = engine.createCoverageEnabledConfiguration(configuration)
        assertFalse("Coverage is not enabled for ordinary execution by default", ideCoverage.isCoverageEnabled)
    }

    fun testOnlyTheNativeCoverageExecutorEnablesWtrCoverage() {
        assertTrue(wtrCoverageEnabled(CoverageExecutor.EXECUTOR_ID))
        assertFalse(wtrCoverageEnabled("Run"))
        assertFalse(wtrCoverageEnabled(WTR_DEBUG_EXECUTOR_ID))
    }

    fun testLoadsLcovIntoTheIdeCoverageDataModel() {
        val sourceDirectory = Files.createTempDirectory("wtr-coverage-source-")
        val source = sourceDirectory.resolve("sample.js")
        Files.writeString(
            source,
            "export function covered() { return true; }\nexport function uncovered() { return false; }\n",
        )
        val localFileSystem = LocalFileSystem.getInstance()
        val sourceRootVirtualFile = checkNotNull(localFileSystem.refreshAndFindFileByNioFile(sourceDirectory))
        ApplicationManager.getApplication().runWriteAction {
            ModuleRootManager.getInstance(module).modifiableModel.apply {
                addContentEntry(sourceRootVirtualFile).addSourceFolder(sourceRootVirtualFile, false)
                commit()
            }
        }
        val sourceVirtualFile = checkNotNull(localFileSystem.refreshAndFindFileByNioFile(source))
        val sourceFile = checkNotNull(PsiManager.getInstance(project).findFile(sourceVirtualFile))
        val directory = Files.createTempDirectory("wtr-lcov-report-")
        val report = directory.resolve("lcov.info")
        Files.writeString(
            report,
            """TN:
SF:sample.js
FN:1,covered
FNDA:1,covered
FN:2,uncovered
FNDA:0,uncovered
FNF:2
FNH:1
DA:1,1
DA:2,0
LF:2
LH:1
end_of_record
""".trimIndent(),
        )

        try {
            val absoluteReport = directory.resolve("absolute-lcov.info")
            WtrCoverageIntegration.rewriteSourcePaths(report, absoluteReport, source.parent)
            val data = WtrLcovCoverageRunner().loadCoverageDataWithReporting(absoluteReport, null)
            assertTrue(Files.readString(absoluteReport).contains("SF:$source"))

            assertNotNull("LCOV should be converted to IntelliJ ProjectData", data)
            val projectData = checkNotNull(data)
            val coveredFiles = projectData.classes.keys
            assertFalse("The report should contain source coverage", coveredFiles.isEmpty())
            assertTrue("The LCOV source path should resolve to the fixture file", coveredFiles.any { it.endsWith("sample.js") })

            val manager = CoverageDataManager.getInstance(project)
            val runner = CoverageRunner.EP_NAME.extensionList.filterIsInstance<WtrLcovCoverageRunner>().single()
            val suite = checkNotNull(manager.addExternalCoverageSuite(absoluteReport, runner))
            try {
                manager.chooseSuitesBundle(CoverageSuitesBundle(suite))
                myFixture.openFileInEditor(sourceFile.virtualFile)
                val document = myFixture.editor.document
                val markup = DocumentMarkupModel.forDocument(document, project, true)
                val colorKey = CoverageLineMarkerRenderer::class.java.getDeclaredField("myKey").apply { isAccessible = true }
                fun markers() = markup.allHighlighters
                    .filter { it.isValid && it.lineMarkerRenderer is CoverageLineMarkerRenderer }
                    .associate {
                        document.getLineNumber(it.startOffset) to
                            colorKey.get(it.lineMarkerRenderer)
                    }
                PlatformTestUtil.waitWithEventsDispatching("Coverage markers were not created", {
                    val actual = markers()
                    0 in actual && 1 in actual
                }, 10)
                assertEquals(CodeInsightColors.LINE_FULL_COVERAGE, markers()[0])
                assertEquals(CodeInsightColors.LINE_NONE_COVERAGE, markers()[1])

                val qualifiedNames = WtrCoverageEngine().getQualifiedNames(sourceFile)
                assertTrue(
                    "The editor lookup names must match an LCOV entry",
                    qualifiedNames.any(projectData.classes::containsKey),
                )
            } finally {
                manager.unregisterCoverageSuite(suite)
            }
        } finally {
            Files.deleteIfExists(report)
            Files.deleteIfExists(directory.resolve("absolute-lcov.info"))
            Files.deleteIfExists(source)
            Files.deleteIfExists(sourceDirectory)
            Files.deleteIfExists(directory)
        }
    }
}