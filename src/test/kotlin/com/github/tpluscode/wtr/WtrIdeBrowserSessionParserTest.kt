package com.github.tpluscode.wtr

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Test

class WtrIdeBrowserSessionParserTest {
    @Test
    fun `parses multiple token-scoped session URLs across fragmented output`() {
        val firstUrl = "http://localhost:8000/one.test.js?wtr-session=session-1"
        val secondUrl = "http://localhost:8000/two.test.js?wtr-session=session-2"
        val firstLine = sessionLine("run-token", "session-1", firstUrl)
        val secondLine = sessionLine("run-token", "session-2", secondUrl)
        val parser = WtrIdeBrowserSessionParser("run-token")

        assertEquals(emptyList<WtrIdeBrowserLauncherEvent>(), parser.accept(firstLine.take(20)))
        assertEquals(
            listOf(
                WtrIdeBrowserLauncherEvent.SessionStarted(WtrIdeBrowserSession("session-1", firstUrl)),
                WtrIdeBrowserLauncherEvent.SessionStarted(WtrIdeBrowserSession("session-2", secondUrl)),
            ),
            parser.accept(firstLine.drop(20) + secondLine),
        )
        assertEquals(emptyList<WtrIdeBrowserLauncherEvent>(), parser.accept(firstLine))
    }

    @Test
    fun `ignores other run tokens and rejects remote or malformed URLs`() {
        val parser = WtrIdeBrowserSessionParser("run-token")
        val remote = "https://example.com/test.js"
        val remoteLine = sessionLine("run-token", "session-1", remote)
        val malformedLine = "WTR_IDE_BROWSER_SESSION:run-token:c2Vzc2lvbi0x:not-base64!\n"

        assertEquals(emptyList<WtrIdeBrowserLauncherEvent>(), parser.accept("WTR_IDE_BROWSER_SESSION:other-token:c2Vzc2lvbi0x:YWJj\n"))
        assertEquals(emptyList<WtrIdeBrowserLauncherEvent>(), parser.accept(remoteLine))
        assertEquals(emptyList<WtrIdeBrowserLauncherEvent>(), parser.accept(malformedLine))
    }

    @Test
    fun `parses ordered session and run stop events once across fragmented output`() {
        val parser = WtrIdeBrowserSessionParser("run-token")
        val sessionStart = sessionLine("run-token", "session-1", "http://localhost:8000/one.test.js")
        val sessionStop = sessionStopLine("run-token", "session-1")
        val runStop = "WTR_IDE_BROWSER_STOP:run-token\r\n"

        assertEquals(
            listOf(
                WtrIdeBrowserLauncherEvent.SessionStarted(
                    WtrIdeBrowserSession("session-1", "http://localhost:8000/one.test.js"),
                ),
                WtrIdeBrowserLauncherEvent.SessionStopped("session-1"),
                WtrIdeBrowserLauncherEvent.RunStopped,
            ),
            parser.accept(sessionStart + sessionStop.take(18)) + parser.accept(sessionStop.drop(18) + runStop + runStop),
        )
        assertEquals(emptyList<WtrIdeBrowserLauncherEvent>(), parser.accept(sessionStop))
    }

    private fun sessionLine(token: String, sessionId: String, url: String): String {
        val encodedSessionId = Base64.getUrlEncoder().withoutPadding().encodeToString(sessionId.toByteArray())
        val encodedUrl = Base64.getUrlEncoder().withoutPadding().encodeToString(url.toByteArray())
        return "WTR_IDE_BROWSER_SESSION:$token:$encodedSessionId:$encodedUrl\r\n"
    }

    private fun sessionStopLine(token: String, sessionId: String): String {
        val encodedSessionId = Base64.getUrlEncoder().withoutPadding().encodeToString(sessionId.toByteArray())
        return "WTR_IDE_BROWSER_SESSION_STOP:$token:$encodedSessionId\r\n"
    }
}