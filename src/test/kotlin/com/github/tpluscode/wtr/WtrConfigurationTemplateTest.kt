package com.github.tpluscode.wtr

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals

class WtrConfigurationTemplateTest : BasePlatformTestCase() {
    fun testTemplateSeedsReusableDefaults() {
        val configuration = WtrConfigurationFactory(WtrConfigurationType())
            .createTemplateConfiguration(myFixture.project) as WtrRunConfiguration

        assertEquals("node", configuration.options.nodeInterpreter)
        assertEquals("", configuration.options.workingDirectory)
        assertEquals(WtrCommandLineBuilder.DEFAULT_RUNNER_PATH, configuration.options.runnerScript)
        assertEquals("", configuration.options.configPath)
        assertEquals("", configuration.options.files)
        assertEquals("", configuration.options.group)
        assertEquals(WtrBrowserSelection.INHERIT.name, configuration.options.browserSelection)
        assertEquals("", configuration.options.additionalArguments)
    }
}