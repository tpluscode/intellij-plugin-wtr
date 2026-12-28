package com.github.tpluscode.wtr

import com.intellij.openapi.application.impl.LaterInvocator
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.UIUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.jdom.Element
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.swing.event.PopupMenuEvent

class WtrConfigurationTemplateTest : BasePlatformTestCase() {
    fun testConfigurationTypeUsesMarketplaceId() {
        val type = WtrConfigurationType()

        assertEquals("WebTestRunner", type.id)
        assertEquals("WebTestRunner", type.configurationFactories.single().id)
    }

    fun testTemplateSeedsReusableDefaults() {
        val configuration = WtrConfigurationFactory(WtrConfigurationType())
            .createTemplateConfiguration(myFixture.project) as WtrRunConfiguration

        assertEquals("node", configuration.options.nodeInterpreter)
        assertEquals("", configuration.options.nodeOptions)
        assertEquals("", configuration.options.workingDirectory)
        assertEquals("", configuration.options.runnerScript)
        assertEquals("", configuration.options.configPath)
        assertEquals("", configuration.options.files)
        assertEquals("", configuration.options.group)
        assertEquals(WtrBrowserSelection.INHERIT.name, configuration.options.browserSelection)
        assertEquals(false, configuration.options.watchEnabled)
        assertEquals(false, configuration.options.updateSnapshots)
        assertEquals(false, configuration.options.emulateBrowserFocus)
        assertEquals("", configuration.options.additionalArguments)
    }

    fun testNodeExecutableEditorUsesPathFallbackAndPreservesExplicitPath() {
        val configuration = WtrConfigurationFactory(WtrConfigurationType())
            .createTemplateConfiguration(myFixture.project) as WtrRunConfiguration
        configuration.options.nodeInterpreter = ""
        val editor = WtrSettingsEditor(myFixture.project)

        editor.resetFrom(configuration)
        assertEquals("node", editor.nodeExecutableResolver())
        editor.applyTo(configuration)
        assertEquals("node", configuration.options.nodeInterpreter)

        configuration.options.nodeInterpreter = "/custom/node/bin/node"
        editor.resetFrom(configuration)
        assertEquals("/custom/node/bin/node", editor.nodeExecutableResolver())
        editor.applyTo(configuration)
        assertEquals("/custom/node/bin/node", configuration.options.nodeInterpreter)
    }

    fun testPersistsRunConfigurationOptions() {
        val factory = WtrConfigurationFactory(WtrConfigurationType())
        val configuration = factory.createTemplateConfiguration(myFixture.project) as WtrRunConfiguration
        configuration.options.nodeInterpreter = "/custom/node/bin/node"
        configuration.options.nodeOptions = "--max-old-space-size=4096"
        configuration.options.watchMode = WtrWatchMode.ON.name
        configuration.options.updateSnapshots = true
        configuration.options.emulateBrowserFocus = true
        val state = Element("configuration")

        configuration.writeExternal(state)
        listOf("manualBrowserDebugging", "ideBrowserDebugging", "coverageMode").forEach { legacyOption ->
            state.addContent(
                Element("option")
                    .setAttribute("name", legacyOption)
                    .setAttribute("value", if (legacyOption == "coverageMode") "ON" else "true"),
            )
        }

        val restored = factory.createTemplateConfiguration(myFixture.project) as WtrRunConfiguration
        restored.readExternal(state)
        val rewrittenState = Element("configuration")
        restored.writeExternal(rewrittenState)

        assertEquals("/custom/node/bin/node", restored.options.nodeInterpreter)
        assertEquals("--max-old-space-size=4096", restored.options.nodeOptions)
        assertEquals(true, restored.options.watchEnabled)
        assertEquals(true, restored.options.updateSnapshots)
        assertEquals(true, restored.options.emulateBrowserFocus)
        assertFalse(rewrittenState.getChildren("option").any {
            it.getAttributeValue("name") in setOf("manualBrowserDebugging", "ideBrowserDebugging", "coverageMode")
        })
    }

    fun testLegacyWatchModesMapToCheckboxState() {
        val options = WtrOptions()

        options.watchMode = WtrWatchMode.ON.name
        assertEquals(true, options.watchEnabled)
        options.watchMode = WtrWatchMode.OFF.name
        assertEquals(false, options.watchEnabled)
        options.watchMode = WtrWatchMode.INHERIT.name
        assertEquals(false, options.watchEnabled)
    }

    fun testRunnerScriptSelectorKeepsCustomValuesAndPersistsSelectedInstallations() {
        val configuration = WtrConfigurationFactory(WtrConfigurationType())
            .createTemplateConfiguration(myFixture.project) as WtrRunConfiguration
        configuration.options.runnerScript = "tools/custom-wtr.js"
        val editor = WtrSettingsEditor(myFixture.project)
        editor.resetFrom(configuration)
        val rootRunner = Path.of("/project/node_modules/@web/test-runner/dist/bin.js")
        val packageRunner = Path.of("/project/packages/app/node_modules/@web/test-runner/dist/bin.js")

        assertTrue(editor.runnerScriptSelector.isEditable)
        editor.setRunnerScriptChoices(listOf(packageRunner, rootRunner), "tools/custom-wtr.js")
        assertEquals("tools/custom-wtr.js", editor.runnerScriptSelector.editor.item)
        editor.applyTo(configuration)
        assertEquals("tools/custom-wtr.js", configuration.options.runnerScript)

        editor.runnerScriptSelector.selectedItem = packageRunner.toString()
        editor.applyTo(configuration)

        assertEquals(packageRunner.toString(), configuration.options.runnerScript)
    }

    fun testRunnerScriptSelectorDoesNotExposeAutoDetectAndLeavesMissingRunnerBlank() {
        val configuration = WtrConfigurationFactory(WtrConfigurationType())
            .createTemplateConfiguration(myFixture.project) as WtrRunConfiguration
        configuration.options.runnerScript = WtrCommandLineBuilder.DEFAULT_RUNNER_PATH
        val editor = WtrSettingsEditor(myFixture.project)
        val projectRoot = Files.createTempDirectory("wtr-empty-runner-project-")
        editor.projectBasePathResolver = { projectRoot }
        editor.runnerDiscovery = { _, _ -> emptyList() }

        editor.resetFrom(configuration)
        PlatformTestUtil.waitWithEventsDispatching("Missing WTR runner did not leave the selector blank", {
            editor.runnerScriptSelector.itemCount == 0 && editor.runnerScriptSelector.editor.item == ""
        }, 5)
        assertEquals("", editor.runnerScriptSelector.editor.item)
        assertFalse((0 until editor.runnerScriptSelector.itemCount).map(editor.runnerScriptSelector::getItemAt)
            .contains("Auto-detect"))
        editor.applyTo(configuration)

        assertEquals("", configuration.options.runnerScript)
    }

    fun testRunnerScriptSelectorPreselectsFirstDiscoveredCandidate() {
        val configuration = WtrConfigurationFactory(WtrConfigurationType())
            .createTemplateConfiguration(myFixture.project) as WtrRunConfiguration
        val editor = WtrSettingsEditor(myFixture.project)
        val closestRunner = Path.of("/project/packages/app/node_modules/@web/test-runner/dist/bin.js")
        val rootRunner = Path.of("/project/node_modules/@web/test-runner/dist/bin.js")
        editor.projectBasePathResolver = { Path.of("/project") }

        editor.resetFrom(configuration)
        editor.setRunnerScriptChoices(listOf(closestRunner, rootRunner), "")

        assertEquals("packages/app/node_modules/@web/test-runner/dist/bin.js", editor.runnerScriptSelector.editor.item)
        assertFalse((0 until editor.runnerScriptSelector.itemCount).map(editor.runnerScriptSelector::getItemAt)
            .contains("Auto-detect"))
        editor.applyTo(configuration)
        assertEquals(closestRunner.toString(), configuration.options.runnerScript)
    }

    fun testRootRunnerSelectionKeepsAbsolutePathWhenDisplayMatchesLegacyDefault() {
        val configuration = WtrConfigurationFactory(WtrConfigurationType())
            .createTemplateConfiguration(myFixture.project) as WtrRunConfiguration
        val editor = WtrSettingsEditor(myFixture.project)
        val root = Path.of("/project")
        val runner = root.resolve(WtrCommandLineBuilder.DEFAULT_RUNNER_PATH)
        editor.projectBasePathResolver = { root }

        editor.resetFrom(configuration)
        editor.setRunnerScriptChoices(listOf(runner), "")

        assertEquals(WtrCommandLineBuilder.DEFAULT_RUNNER_PATH, editor.runnerScriptSelector.editor.item)
        editor.applyTo(configuration)
        assertEquals(runner.toString(), configuration.options.runnerScript)
    }

    fun testSavedAbsoluteRunnerDisplaysRelativeAndPersistsUnchanged() {
        val configuration = WtrConfigurationFactory(WtrConfigurationType())
            .createTemplateConfiguration(myFixture.project) as WtrRunConfiguration
        val editor = WtrSettingsEditor(myFixture.project)
        val root = Path.of("/project")
        val runner = root.resolve("packages/app/node_modules/@web/test-runner/dist/bin.js")
        configuration.options.runnerScript = runner.toString()
        editor.projectBasePathResolver = { root }

        editor.resetFrom(configuration)

        assertEquals("packages/app/node_modules/@web/test-runner/dist/bin.js", editor.runnerScriptSelector.editor.item)
        editor.applyTo(configuration)
        assertEquals(runner.toString(), configuration.options.runnerScript)
    }

    fun testRunnerScriptDropdownKeepsExternalPathsAbsolute() {
        val configuration = WtrConfigurationFactory(WtrConfigurationType())
            .createTemplateConfiguration(myFixture.project) as WtrRunConfiguration
        val editor = WtrSettingsEditor(myFixture.project)
        val projectRunner = Path.of("/project/node_modules/@web/test-runner/dist/bin.js")
        val externalRunner = Path.of("/other-project/node_modules/@web/test-runner/dist/bin.js")
        editor.projectBasePathResolver = { Path.of("/project") }

        editor.resetFrom(configuration)
        editor.setRunnerScriptChoices(listOf(projectRunner, externalRunner), externalRunner.toString())

        assertEquals(externalRunner.toString(), editor.runnerScriptSelector.editor.item)
        editor.applyTo(configuration)
        assertEquals(externalRunner.toString(), configuration.options.runnerScript)
    }

    fun testRunnerScriptDropdownDiscoversAndSelectsClosestInstallation() {
        val projectRoot = Files.createTempDirectory("wtr-runner-dropdown-project-")
        val workingDirectory = projectRoot.resolve("packages/app").apply { Files.createDirectories(this) }
        val closestRunner = workingDirectory.resolve(WtrCommandLineBuilder.DEFAULT_RUNNER_PATH).toFile().apply {
            parentFile.mkdirs()
            writeText("")
        }
        val rootRunner = projectRoot.resolve(WtrCommandLineBuilder.DEFAULT_RUNNER_PATH).toFile().apply {
            parentFile.mkdirs()
            writeText("")
        }
        projectRoot.resolve("packages/docs/${WtrCommandLineBuilder.DEFAULT_RUNNER_PATH}").toFile().apply {
            parentFile.mkdirs()
            writeText("")
        }
        val configuration = WtrConfigurationFactory(WtrConfigurationType())
            .createTemplateConfiguration(myFixture.project) as WtrRunConfiguration
        configuration.options.workingDirectory = "packages/app"
        val editor = WtrSettingsEditor(myFixture.project)
        editor.projectBasePathResolver = { projectRoot }

        editor.resetFrom(configuration)

        PlatformTestUtil.waitWithEventsDispatching("WTR entry scripts were not discovered", {
            (0 until editor.runnerScriptSelector.itemCount).any {
                editor.runnerScriptSelector.getItemAt(it) == "packages/app/node_modules/@web/test-runner/dist/bin.js"
            }
        }, 5)
        assertEquals("packages/app/node_modules/@web/test-runner/dist/bin.js", editor.runnerScriptSelector.editor.item)
        assertEquals(
            listOf(
                "packages/app/node_modules/@web/test-runner/dist/bin.js",
                WtrCommandLineBuilder.DEFAULT_RUNNER_PATH,
                "packages/docs/node_modules/@web/test-runner/dist/bin.js",
            ),
            (0 until editor.runnerScriptSelector.itemCount).map(editor.runnerScriptSelector::getItemAt),
        )
        editor.applyTo(configuration)
        assertEquals(closestRunner.absolutePath, configuration.options.runnerScript)
    }

    fun testRunnerScriptDropdownDiscoversWhileConfigurationDialogIsModal() {
        val projectRoot = Files.createTempDirectory("wtr-modal-runner-dropdown-project-")
        val runner = projectRoot.resolve(WtrCommandLineBuilder.DEFAULT_RUNNER_PATH).toFile().apply {
            parentFile.mkdirs()
            writeText("")
        }
        val configuration = WtrConfigurationFactory(WtrConfigurationType())
            .createTemplateConfiguration(myFixture.project) as WtrRunConfiguration
        val editor = WtrSettingsEditor(myFixture.project)
        editor.projectBasePathResolver = { projectRoot }
        val modalEntity = Any()

        LaterInvocator.enterModal(modalEntity)
        try {
            editor.resetFrom(configuration)

            PlatformTestUtil.waitWithEventsDispatching("WTR entry script was not discovered in a modal dialog", {
                editor.runnerScriptSelector.editor.item == WtrCommandLineBuilder.DEFAULT_RUNNER_PATH
            }, 3)
        } finally {
            LaterInvocator.leaveModal(modalEntity)
        }

        assertEquals(WtrCommandLineBuilder.DEFAULT_RUNNER_PATH, editor.runnerScriptSelector.editor.item)
    }

    fun testMissingRunnerDoesNotBlockConfigurationValidation() {
        val configuration = WtrConfigurationFactory(WtrConfigurationType())
            .createTemplateConfiguration(myFixture.project) as WtrRunConfiguration
        configuration.options.workingDirectory = Files.createTempDirectory("wtr-missing-runner-validation-").toString()

        configuration.checkConfiguration()
    }

    fun testOpeningGroupDropdownLoadsChoicesAndPreservesManualValue() {
        val configuration = WtrConfigurationFactory(WtrConfigurationType())
            .createTemplateConfiguration(myFixture.project) as WtrRunConfiguration
        val editor = WtrSettingsEditor(myFixture.project)
        val loadFinished = CountDownLatch(1)
        val projectRoot = Files.createTempDirectory("wtr-group-dropdown-project-")
        editor.isProjectTrusted = { true }
        editor.projectBasePathResolver = { projectRoot }
        editor.nodeExecutableResolver = { "node" }
        editor.groupLoader = { _, _, _, _, _ ->
            loadFinished.countDown()
            listOf("unit", "browser")
        }
        editor.resetFrom(configuration)
        editor.groupSelector.editor.item = "custom-group"
        assertEquals("Config evaluation should wait until the dropdown is opened.", 1L, loadFinished.count)

        val modalEntity = Any()
        LaterInvocator.enterModal(modalEntity)
        try {
            openGroupDropdown(editor)

            assertTrue("Group loading should start when the dropdown opens.", loadFinished.await(5, TimeUnit.SECONDS))
            PlatformTestUtil.waitWithEventsDispatching("WTR groups were not added to the dropdown", {
                groupChoices(editor).contains("browser")
            }, 5)
        } finally {
            LaterInvocator.leaveModal(modalEntity)
        }
        assertEquals("custom-group", editor.groupSelector.editor.item)
        assertTrue(groupChoices(editor).contains("custom-group"))
    }

    fun testOpeningGroupDropdownLoadsGroupsFromAutomaticallyDiscoveredConfig() {
        val configuration = WtrConfigurationFactory(WtrConfigurationType())
            .createTemplateConfiguration(myFixture.project) as WtrRunConfiguration
        val editor = WtrSettingsEditor(myFixture.project)
        val projectRoot = Files.createTempDirectory("wtr-auto-group-config-")
        Files.writeString(
            projectRoot.resolve("web-test-runner.config.mjs"),
            "export default { files: 'test/**/*.test.js', groups: [{ name: 'unit' }, { name: 'browser' }] };",
        )
        editor.isProjectTrusted = { true }
        editor.projectBasePathResolver = { projectRoot }
        editor.nodeExecutableResolver = { "node" }
        editor.resetFrom(configuration)

        val modalEntity = Any()
        LaterInvocator.enterModal(modalEntity)
        try {
            openGroupDropdown(editor)

            PlatformTestUtil.waitWithEventsDispatching("Groups from the discovered WTR config were not loaded", {
                groupChoices(editor).containsAll(listOf("default", "unit", "browser"))
            }, 10)
        } finally {
            LaterInvocator.leaveModal(modalEntity)
        }
    }

    fun testGroupLoadingRetriesWhenRunnerDiscoveryChangesTheEffectiveRunner() {
        val configuration = WtrConfigurationFactory(WtrConfigurationType())
            .createTemplateConfiguration(myFixture.project) as WtrRunConfiguration
        val editor = WtrSettingsEditor(myFixture.project)
        val projectRoot = Files.createTempDirectory("wtr-group-runner-race-")
        Files.writeString(
            projectRoot.resolve("web-test-runner.config.mjs"),
            "export default { groups: [{ name: 'unit' }] };",
        )
        val runnerPath = projectRoot.resolve("custom-runner.js")
        Files.writeString(runnerPath, "")
        val runnerDiscoveryStarted = CountDownLatch(1)
        val releaseRunnerDiscovery = CountDownLatch(1)
        val firstLoadStarted = CountDownLatch(1)
        val releaseFirstLoad = CountDownLatch(1)
        val secondLoadStarted = CountDownLatch(1)
        val loadCount = AtomicInteger()
        val secondLoadRunner = AtomicReference<Path?>()
        editor.isProjectTrusted = { true }
        editor.projectBasePathResolver = { projectRoot }
        editor.nodeExecutableResolver = { "node" }
        editor.runnerDiscovery = { _, _ ->
            runnerDiscoveryStarted.countDown()
            check(releaseRunnerDiscovery.await(5, TimeUnit.SECONDS))
            listOf(runnerPath)
        }
        editor.groupLoader = { _, _, _, _, runner ->
            if (loadCount.incrementAndGet() == 1) {
                firstLoadStarted.countDown()
                check(releaseFirstLoad.await(5, TimeUnit.SECONDS))
                listOf("stale-group")
            } else {
                secondLoadRunner.set(runner)
                secondLoadStarted.countDown()
                listOf("fresh-group")
            }
        }

        val modalEntity = Any()
        LaterInvocator.enterModal(modalEntity)
        try {
            editor.resetFrom(configuration)
            assertTrue("Runner discovery did not start.", runnerDiscoveryStarted.await(5, TimeUnit.SECONDS))
            openGroupDropdown(editor)
            assertTrue("The initial group load did not start.", firstLoadStarted.await(5, TimeUnit.SECONDS))
            releaseRunnerDiscovery.countDown()
            PlatformTestUtil.waitWithEventsDispatching("The runner selection was not refreshed", {
                editor.runnerScriptSelector.editor.item == "custom-runner.js"
            }, 5)
            releaseFirstLoad.countDown()
            PlatformTestUtil.waitWithEventsDispatching("The group load was not retried with the discovered runner", {
                secondLoadStarted.count == 0L
            }, 5)
            PlatformTestUtil.waitWithEventsDispatching("The refreshed WTR group choices were not loaded", {
                groupChoices(editor).contains("fresh-group")
            }, 5)
            assertEquals(runnerPath, secondLoadRunner.get())
            assertFalse(groupChoices(editor).contains("stale-group"))
        } finally {
            releaseRunnerDiscovery.countDown()
            releaseFirstLoad.countDown()
            LaterInvocator.leaveModal(modalEntity)
        }
    }

    fun testOpeningGroupDropdownDoesNotEvaluateConfigInUntrustedProject() {
        val configuration = WtrConfigurationFactory(WtrConfigurationType())
            .createTemplateConfiguration(myFixture.project) as WtrRunConfiguration
        val editor = WtrSettingsEditor(myFixture.project)
        val loadCount = AtomicInteger()
        editor.isProjectTrusted = { false }
        editor.groupLoader = { _, _, _, _, _ ->
            loadCount.incrementAndGet()
            listOf("should-not-load")
        }
        editor.resetFrom(configuration)

        openGroupDropdown(editor)

        assertEquals(0, loadCount.get())
        assertTrue(editor.groupSelector.toolTipText.orEmpty().contains("untrusted projects"))
    }

    fun testOutdatedGroupLoadCannotReplaceNewerChoices() {
        val configuration = WtrConfigurationFactory(WtrConfigurationType())
            .createTemplateConfiguration(myFixture.project) as WtrRunConfiguration
        val editor = WtrSettingsEditor(myFixture.project)
        val loadCount = AtomicInteger()
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val firstFinished = CountDownLatch(1)
        val projectRoot = Files.createTempDirectory("wtr-stale-group-project-")
        editor.isProjectTrusted = { true }
        editor.projectBasePathResolver = { projectRoot }
        editor.nodeExecutableResolver = { "node" }
        editor.groupLoader = { _, _, _, _, _ ->
            if (loadCount.incrementAndGet() == 1) {
                firstStarted.countDown()
                try {
                    check(releaseFirst.await(5, TimeUnit.SECONDS))
                } finally {
                    firstFinished.countDown()
                }
                listOf("stale-group")
            } else {
                listOf("fresh-group")
            }
        }
        editor.resetFrom(configuration)

        openGroupDropdown(editor)
        assertTrue("The first group load did not start.", firstStarted.await(5, TimeUnit.SECONDS))
        openGroupDropdown(editor)
        PlatformTestUtil.waitWithEventsDispatching("The newer WTR group choices were not loaded", {
            groupChoices(editor).contains("fresh-group")
        }, 5)

        releaseFirst.countDown()
        assertTrue("The stale group load did not finish.", firstFinished.await(5, TimeUnit.SECONDS))
        UIUtil.dispatchAllInvocationEvents()
        assertTrue(groupChoices(editor).contains("fresh-group"))
        assertFalse(groupChoices(editor).contains("stale-group"))
    }

    private fun openGroupDropdown(editor: WtrSettingsEditor) {
        val event = PopupMenuEvent(editor.groupSelector)
        editor.groupSelector.popupMenuListeners.forEach { it.popupMenuWillBecomeVisible(event) }
    }

    private fun groupChoices(editor: WtrSettingsEditor): List<String> =
        (0 until editor.groupSelector.itemCount).map(editor.groupSelector::getItemAt)
}