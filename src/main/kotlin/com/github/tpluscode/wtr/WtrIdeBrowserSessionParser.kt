package com.github.tpluscode.wtr

import java.net.URI
import java.util.Base64
import java.util.Locale

internal data class WtrIdeBrowserSession(val sessionId: String, val url: String)

internal sealed class WtrIdeBrowserLauncherEvent {
    data class SessionStarted(val session: WtrIdeBrowserSession) : WtrIdeBrowserLauncherEvent()
    data class SessionStopped(val sessionId: String) : WtrIdeBrowserLauncherEvent()
    object RunStopped : WtrIdeBrowserLauncherEvent()
}

internal class WtrIdeBrowserSessionParser(private val token: String) {
    private val currentLine = StringBuilder()
    private var ignoreCurrentLine = false
    private val seenSessionIds = mutableSetOf<String>()
    private var runStopSeen = false

    fun accept(output: String): List<WtrIdeBrowserLauncherEvent> {
        val events = mutableListOf<WtrIdeBrowserLauncherEvent>()
        output.forEach { character ->
            if (character == '\n') {
                val line = if (ignoreCurrentLine) null else currentLine.toString().trimEnd('\r')
                currentLine.setLength(0)
                ignoreCurrentLine = false
                if (line != null) parseEventLine(line)?.let(events::add)
            } else if (!ignoreCurrentLine) {
                if (currentLine.length >= MAX_LINE_LENGTH) {
                    currentLine.setLength(0)
                    ignoreCurrentLine = true
                } else {
                    currentLine.append(character)
                }
            }
        }
        return events
    }

    private fun parseEventLine(line: String): WtrIdeBrowserLauncherEvent? {
        val runStopPrefix = "$RUN_STOP_MARKER$token"
        if (line == runStopPrefix && !runStopSeen) {
            runStopSeen = true
            return WtrIdeBrowserLauncherEvent.RunStopped
        }

        parseSessionStopLine(line)?.let { sessionId ->
            return WtrIdeBrowserLauncherEvent.SessionStopped(sessionId)
        }

        val session = parseSessionStartLine(line) ?: return null
        if (!seenSessionIds.add(session.sessionId)) return null
        return WtrIdeBrowserLauncherEvent.SessionStarted(session)
    }

    private fun parseSessionStartLine(line: String): WtrIdeBrowserSession? {
        val prefix = "$SESSION_MARKER$token:"
        if (!line.startsWith(prefix)) return null
        val parts = line.substring(prefix.length).split(':', limit = 2)
        if (parts.size != 2) return null
        val sessionId = decode(parts[0])?.takeIf { it.isNotBlank() && it.toByteArray(Charsets.UTF_8).size <= MAX_SESSION_ID_BYTES }
            ?: return null
        val decodedUrl = decode(parts[1]) ?: return null
        val uri = runCatching { URI(decodedUrl) }.getOrNull() ?: return null
        val host = uri.host?.removePrefix("[")?.removeSuffix("]")?.lowercase(Locale.ROOT) ?: return null
        if (uri.scheme?.lowercase(Locale.ROOT) !in WEB_SCHEMES || host !in LOCAL_HOSTS || uri.userInfo != null) return null
        return WtrIdeBrowserSession(sessionId, uri.toString())
    }

    private fun parseSessionStopLine(line: String): String? {
        val prefix = "$SESSION_STOP_MARKER$token:"
        if (!line.startsWith(prefix)) return null
        val sessionId = decode(line.substring(prefix.length))
            ?.takeIf { it.isNotBlank() && it.toByteArray(Charsets.UTF_8).size <= MAX_SESSION_ID_BYTES }
            ?: return null
        return sessionId.takeIf { stoppedSessionIds.add(it) }
    }

    private fun decode(value: String): String? {
        if (value.isEmpty()) return null
        val bytes = runCatching { Base64.getUrlDecoder().decode(value) }.getOrNull() ?: return null
        val decoded = String(bytes, Charsets.UTF_8)
        val canonical = Base64.getUrlEncoder().withoutPadding().encodeToString(decoded.toByteArray(Charsets.UTF_8))
        return decoded.takeIf { canonical == value }
    }

    private companion object {
        const val SESSION_MARKER = "WTR_IDE_BROWSER_SESSION:"
        const val SESSION_STOP_MARKER = "WTR_IDE_BROWSER_SESSION_STOP:"
        const val RUN_STOP_MARKER = "WTR_IDE_BROWSER_STOP:"
        const val MAX_LINE_LENGTH = 16_384
        const val MAX_SESSION_ID_BYTES = 128
        val WEB_SCHEMES = setOf("http", "https")
        val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "::1")
    }

    private val stoppedSessionIds = mutableSetOf<String>()
}