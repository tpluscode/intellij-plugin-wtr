package com.github.tpluscode.wtr

import com.intellij.lang.javascript.psi.JSCallExpression
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class WtrMochaRunConfigurationProducerTest : BasePlatformTestCase() {
    fun testSuiteAndTestActionsUseTheSameWholeFileConfiguration() {
        val file = myFixture.addFileToProject(
            "tests/example.test.js",
            "describe('suite', () => { it('works', () => {}); });",
        )
        val declarations = calls(file)
        val producer = WtrMochaRunConfigurationProducer()
        val configurations = declarations.map { declaration ->
            newConfiguration().apply {
                options.workingDirectory = file.virtualFile.parent.parent.path
                assertTrue(producer.configureFromElement(this, declaration))
            }
        }

        assertEquals(2, configurations.size)
        configurations.forEach { configuration ->
            assertEquals("tests/example.test.js", configuration.options.files)
            assertEquals("tests/example.test.js", configuration.options.mochaTestFile)
            assertEquals("", configuration.options.mochaGrep)
            assertEquals("tests/example.test.js", configuration.name)
        }
        assertEquals(configurations[0].name, configurations[1].name)
        assertTrue(producer.isConfigurationForElement(configurations[0], declarations[1]))
        assertTrue(WtrMochaTestSelector.fromDeclaration(declarations[0])!!.isTopLevelDescribe)
        assertFalse(WtrMochaTestSelector.fromDeclaration(declarations[1])!!.isTopLevelDescribe)
    }

    fun testDifferentFilesProduceDifferentWholeFileConfigurations() {
        val firstFile = myFixture.addFileToProject("tests/first.test.js", "describe('first', () => {});")
        val secondFile = myFixture.addFileToProject("tests/second.test.js", "it('second', () => {});")
        val producer = WtrMochaRunConfigurationProducer()
        val first = newConfiguration().apply {
            options.workingDirectory = firstFile.virtualFile.parent.parent.path
            assertTrue(producer.configureFromElement(this, calls(firstFile).single()))
        }
        val second = newConfiguration().apply {
            options.workingDirectory = secondFile.virtualFile.parent.parent.path
            assertTrue(producer.configureFromElement(this, calls(secondFile).single()))
        }

        assertEquals("tests/first.test.js", first.options.mochaTestFile)
        assertEquals("tests/second.test.js", second.options.mochaTestFile)
        assertFalse(first.name == second.name)
        assertFalse(producer.isConfigurationForElement(first, calls(secondFile).single()))
    }

    fun testDoesNotCreateConfigurationForUnsupportedDeclaration() {
        val file = myFixture.addFileToProject(
            "tests/example.test.js",
            "context('suite', () => { it('works', () => {}); });",
        )
        val declaration = calls(file).single { it.methodExpression?.text == "context" }

        assertFalse(WtrMochaRunConfigurationProducer().configureFromElement(newConfiguration(), declaration))
    }

    fun testScopedRunRejectsArgumentsThatCouldBroadenTheSelection() {
        val configuration = newConfiguration().apply {
            options.files = "example.test.js"
            options.mochaTestFile = "example.test.js"
            options.mochaGrep = "legacy title filter"
            options.additionalArguments = "--watch"
        }

        assertConfigurationRejected(configuration)
    }

    fun testScopedRunRejectsAChangedFilePattern() {
        val configuration = newConfiguration().apply {
            options.files = "**/*.test.js"
            options.mochaTestFile = "example.test.js"
            options.mochaGrep = "legacy title filter"
        }

        assertConfigurationRejected(configuration)
    }

    private fun assertConfigurationRejected(configuration: WtrRunConfiguration) {
        try {
            configuration.checkConfiguration()
            fail("Expected a scoped-run validation error")
        } catch (_: RuntimeConfigurationError) {
            return
        }
    }

    private fun newConfiguration() = WtrRunConfiguration(
        myFixture.project,
        WtrConfigurationFactory(WtrConfigurationType()),
        "Template",
    )

    private fun calls(file: com.intellij.psi.PsiFile): List<JSCallExpression> =
        PsiTreeUtil.findChildrenOfType(file, JSCallExpression::class.java).toList()
}