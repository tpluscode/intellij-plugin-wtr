package com.github.tpluscode.wtr

import com.intellij.psi.PsiElement
import java.nio.file.Path

class WtrJavaScriptIntegration : WtrOptionalFeatures {
    override fun isTopLevelDescribeInFile(contextElement: PsiElement?, expectedFile: Path): Boolean =
        WtrMochaTestSelector.isTopLevelDescribeInFile(contextElement, expectedFile)
}