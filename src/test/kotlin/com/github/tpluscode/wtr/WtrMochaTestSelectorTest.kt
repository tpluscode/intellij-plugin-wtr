package com.github.tpluscode.wtr

import com.intellij.lang.javascript.psi.JSCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.nio.file.Path
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

class WtrMochaTestSelectorTest : BasePlatformTestCase() {
    fun testStaticDeclarationIsSupported() {
        val file = myFixture.configureByText(
            "example.test.js",
            """
            describe('outer', () => {
              describe('inner', () => {
                it('works', () => {});
              });
            });
            """.trimIndent(),
        )
        val declaration = calls(file).single { it.methodExpression?.text == "it" }

        val selection = WtrMochaTestSelector.fromDeclaration(declaration)

        assertNotNull(selection)
        assertFalse(selection!!.isTopLevelDescribe)
    }

    fun testTopLevelDescribeMatchesItsOwnFile() {
        val file = myFixture.configureByText(
            "example.test.js",
            "describe('outer', () => { it('works', () => {}); });",
        )
        val declaration = calls(file).first { it.methodExpression?.text == "describe" }

        assertTrue(WtrMochaTestSelector.isTopLevelDescribeInFile(declaration, Path.of(file.virtualFile.path)))
    }

    fun testNestedDescribeAndIndividualTestAreNotTopLevel() {
        val file = myFixture.configureByText(
            "example.test.js",
            "describe('outer', () => { describe('inner', () => { it('works', () => {}); }); });",
        )
        val declarations = calls(file)
        val outerDescribe = declarations.first { it.methodExpression?.text == "describe" }
        val innerDescribe = declarations.last { it.methodExpression?.text == "describe" }
        val test = declarations.single { it.methodExpression?.text == "it" }
        val expectedFile = Path.of(file.virtualFile.path)

        assertTrue(WtrMochaTestSelector.isTopLevelDescribeInFile(outerDescribe, expectedFile))
        assertFalse(WtrMochaTestSelector.isTopLevelDescribeInFile(innerDescribe, expectedFile))
        assertFalse(WtrMochaTestSelector.isTopLevelDescribeInFile(test, expectedFile))
    }

    fun testMissingUnrelatedOrDifferentFileContextDoesNotMatch() {
        val file = myFixture.configureByText(
            "example.test.js",
            "const setup = initialize(); describe('outer', () => {});",
        )
        val unrelatedCall = calls(file).single { it.methodExpression?.text == "initialize" }
        val declaration = calls(file).single { it.methodExpression?.text == "describe" }
        val expectedFile = Path.of(file.virtualFile.path)

        assertFalse(WtrMochaTestSelector.isTopLevelDescribeInFile(null, expectedFile))
        assertFalse(WtrMochaTestSelector.isTopLevelDescribeInFile(unrelatedCall, expectedFile))
        assertFalse(WtrMochaTestSelector.isTopLevelDescribeInFile(declaration, expectedFile.resolveSibling("other.test.js")))
    }

    fun testDynamicTitleIsSupportedBecauseTheWholeFileRuns() {
        val file = myFixture.configureByText(
            "example.test.js",
            """
            describe('suite', () => { it(testName, () => {}); });
            """.trimIndent(),
        )
        val test = calls(file).single { it.methodExpression?.text == "it" }

        val selection = WtrMochaTestSelector.fromDeclaration(test)

        assertEquals("it", selection?.title)
    }

    fun testDeclarationInsideDynamicControlFlowIsSupportedForWholeFileRun() {
        val file = myFixture.configureByText(
            "loop.test.js",
            "describe('suite', () => { for (const name of names) { it(name, () => {}); } });",
        )
        val test = calls(file).single { it.methodExpression?.text == "it" }

        assertNotNull(WtrMochaTestSelector.fromDeclaration(test))
    }

    fun testRejectsUnsupportedMochaAliases() {
        val aliasFile = myFixture.configureByText(
            "alias.test.js",
            "context('suite', () => { it('works', () => {}); });",
        )
        val alias = calls(aliasFile).single { it.methodExpression?.text == "context" }
        assertNull(WtrMochaTestSelector.fromDeclaration(alias))
    }

    fun testRejectsQualifiedMochaDeclarations() {
        val file = myFixture.configureByText(
            "qualified.test.js",
            "mocha.describe('suite', () => { it('works', () => {}); });",
        )
        val declaration = calls(file).first { it.methodExpression?.text == "mocha.describe" }

        assertNull(WtrMochaTestSelector.fromDeclaration(declaration))
    }

    fun testStaticDeclarationInsideDynamicControlFlowIsSupportedForWholeFileRun() {
        val file = myFixture.configureByText(
            "loop.test.js",
            "describe('suite', () => { for (const name of names) { it('same', () => {}); } });",
        )
        val test = calls(file).single { it.methodExpression?.text == "it" }

        assertNotNull(WtrMochaTestSelector.fromDeclaration(test))
    }

    private fun calls(file: com.intellij.psi.PsiFile): List<JSCallExpression> =
        PsiTreeUtil.findChildrenOfType(file, JSCallExpression::class.java).toList()
}