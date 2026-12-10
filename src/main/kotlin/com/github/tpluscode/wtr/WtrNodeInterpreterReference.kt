package com.github.tpluscode.wtr

internal object WtrNodeInterpreterReference {
    fun resolveLocalExecutable(referenceName: String): String = referenceName.trim().ifEmpty { "node" }
}