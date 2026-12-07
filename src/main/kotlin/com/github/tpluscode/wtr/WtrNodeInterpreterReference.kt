package com.github.tpluscode.wtr

import com.intellij.javascript.nodejs.interpreter.NodeJsInterpreterRef

internal object WtrNodeInterpreterReference {
    fun create(value: String): NodeJsInterpreterRef = NodeJsInterpreterRef.create(value.takeIf(String::isNotEmpty))

    fun toStoredValue(reference: NodeJsInterpreterRef): String =
        if (reference.isProjectRef()) "" else reference.referenceName.orEmpty()
}