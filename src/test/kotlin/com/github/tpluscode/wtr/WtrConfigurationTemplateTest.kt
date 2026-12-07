package com.github.tpluscode.wtr

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.jdom.Element

class WtrConfigurationTemplateTest : BasePlatformTestCase() {
    fun testTemplateSeedsReusableDefaults() {
        val configuration = WtrConfigurationFactory(WtrConfigurationType())
            .createTemplateConfiguration(myFixture.project) as WtrRunConfiguration

        assertEquals("node", configuration.options.nodeInterpreter)
        assertEquals("", configuration.options.nodeOptions)
        assertEquals("", configuration.options.workingDirectory)
        assertEquals(WtrCommandLineBuilder.DEFAULT_RUNNER_PATH, configuration.options.runnerScript)
        assertEquals("", configuration.options.configPath)
        assertEquals("", configuration.options.files)
        assertEquals("", configuration.options.group)
        assertEquals(WtrBrowserSelection.INHERIT.name, configuration.options.browserSelection)
        assertEquals(false, configuration.options.watchEnabled)
        assertEquals(false, configuration.options.updateSnapshots)
        assertEquals("", configuration.options.additionalArguments)
    }

    fun testPersistsNodeInterpreterAndNodeOptions() {
        val factory = WtrConfigurationFactory(WtrConfigurationType())
        val configuration = factory.createTemplateConfiguration(myFixture.project) as WtrRunConfiguration
        configuration.options.nodeInterpreter = "/custom/node/bin/node"
        configuration.options.nodeOptions = "--max-old-space-size=4096"
        configuration.options.watchMode = WtrWatchMode.ON.name
        configuration.options.updateSnapshots = true
        val state = Element("configuration")

        configuration.writeExternal(state)

        val restored = factory.createTemplateConfiguration(myFixture.project) as WtrRunConfiguration
        restored.readExternal(state)

        assertEquals("/custom/node/bin/node", restored.options.nodeInterpreter)
        assertEquals("--max-old-space-size=4096", restored.options.nodeOptions)
        assertEquals(true, restored.options.watchEnabled)
        assertEquals(true, restored.options.updateSnapshots)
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
}