package com.github.tpluscode.wtr

internal class WtrDebugWarningParser {
    private val currentLine = StringBuilder()
    private var ignoreCurrentLine = false
    private var foundWarning = false

    fun accept(output: String): String? {
        if (foundWarning) return null

        output.forEach { character ->
            if (character == '\n') {
                val warning = if (ignoreCurrentLine) null else parseWarning(currentLine.toString())
                currentLine.setLength(0)
                ignoreCurrentLine = false
                if (warning != null) {
                    foundWarning = true
                    return warning
                }
            } else if (!ignoreCurrentLine) {
                if (currentLine.length >= MAX_LINE_LENGTH) {
                    currentLine.setLength(0)
                    ignoreCurrentLine = true
                } else {
                    currentLine.append(character)
                }
            }
        }
        return null
    }

    private fun parseWarning(line: String): String? {
        val cleanLine = ANSI_ESCAPE.replace(line, "").trimEnd('\r')
        val markerIndex = cleanLine.indexOf(WARNING_MARKER)
        if (markerIndex < 0) return null
        return cleanLine.substring(markerIndex + WARNING_MARKER.length).trim().takeIf(String::isNotEmpty)
    }

    private companion object {
        const val WARNING_MARKER = "WTR_IDE_DEBUG_WARNING:"
        const val MAX_LINE_LENGTH = 4096
        val ANSI_ESCAPE = Regex("\\u001B\\[[0-?]*[ -/]*[@-~]")
    }
}