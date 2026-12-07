package com.github.tpluscode.wtr

import com.intellij.lang.javascript.psi.JSCallExpression
import com.intellij.lang.javascript.psi.JSLiteralExpression
import com.intellij.lang.javascript.psi.JSReferenceExpression
import com.intellij.psi.PsiElement
import java.nio.file.Path

internal data class WtrMochaTestSelection(
    val title: String,
    val isTopLevelDescribe: Boolean,
)

internal object WtrMochaTestSelector {
    private val supportedDeclarations = setOf("describe", "it")

    fun fromDeclaration(declaration: JSCallExpression): WtrMochaTestSelection? {
        val declarationName = declarationName(declaration) ?: return null

        val title = (declaration.arguments.firstOrNull() as? JSLiteralExpression)
            ?.takeIf(JSLiteralExpression::isStringLiteral)
            ?.stringValue
            ?.takeIf(String::isNotBlank)
            ?: declarationName
        val isTopLevelDescribe = declarationName == "describe" &&
            generateSequence(declaration.parent) { it.parent }
                .filterIsInstance<JSCallExpression>()
                .none { declarationName(it) != null }
        return WtrMochaTestSelection(title, isTopLevelDescribe)
    }

    fun isTopLevelDescribeInFile(contextElement: PsiElement?, expectedFile: Path): Boolean {
        val declaration = generateSequence(contextElement) { it.parent }
            .filterIsInstance<JSCallExpression>()
            .firstOrNull { fromDeclaration(it) != null }
            ?: return false
        if (fromDeclaration(declaration)?.isTopLevelDescribe != true) return false

        val virtualFile = declaration.containingFile?.virtualFile ?: return false
        return Path.of(virtualFile.path).toAbsolutePath().normalize() == expectedFile.toAbsolutePath().normalize()
    }

    private fun declarationName(declaration: JSCallExpression): String? {
        val method = declaration.methodExpression as? JSReferenceExpression ?: return null
        if (method.qualifier != null) return null
        return method.referenceName?.takeIf(supportedDeclarations::contains)
    }
}