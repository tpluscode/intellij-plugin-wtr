package com.github.tpluscode.wtr

import com.intellij.javascript.nodejs.interpreter.NodeJsInterpreterRef
import com.intellij.javascript.nodejs.interpreter.local.NodeJsLocalInterpreter
import com.intellij.openapi.project.Project

internal object WtrNodeInterpreterReference {
    fun create(value: String): NodeJsInterpreterRef = NodeJsInterpreterRef.create(value.takeIf(String::isNotEmpty))

    fun toStoredValue(reference: NodeJsInterpreterRef): String =
        if (reference.isProjectRef()) "" else reference.referenceName.orEmpty()

    fun resolveLocalExecutable(project: Project, referenceName: String): String {
        val storedReference = referenceName.takeIf(String::isNotEmpty)
        val interpreter = try {
            create(referenceName).resolve(project)
        } catch (exception: Exception) {
            if (storedReference != null) return storedReference
            throw IllegalArgumentException("Unable to resolve the project Node.js interpreter.", exception)
        }
        val localInterpreter = NodeJsLocalInterpreter.tryCast(interpreter)
            ?: throw IllegalArgumentException("Only local Node.js interpreters are supported by Web Test Runner.")
        return localInterpreter.interpreterSystemDependentPath
    }
}