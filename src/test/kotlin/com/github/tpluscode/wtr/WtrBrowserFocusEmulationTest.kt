package com.github.tpluscode.wtr

import org.junit.Assert.assertEquals
import org.junit.Test

class WtrBrowserFocusEmulationTest {
    @Test
    fun `uses a blank bootstrap page only when focus emulation is enabled`() {
        val targetUrl = "http://localhost:8000/test/focus.test.js?wtr-session=one"

        assertEquals(targetUrl, wtrIdeBrowserInitialUrl(targetUrl, false))
        assertEquals("about:blank", wtrIdeBrowserInitialUrl(targetUrl, true))
    }

    @Test
    fun `navigates to the WTR page only after focus emulation succeeds`() {
        val targetUrl = "http://localhost:8000/test/focus.test.js?wtr-session=one"
        val events = mutableListOf<String>()
        lateinit var focusSucceeded: () -> Unit
        lateinit var navigationSucceeded: () -> Unit

        runWtrFocusEmulationHandshake(
            targetUrl,
            enableFocus = { onSuccess, _ ->
                events += "focus"
                focusSucceeded = onSuccess
            },
            navigate = { url, onSuccess, _ ->
                events += "navigate:$url"
                navigationSucceeded = onSuccess
            },
            onReady = { events += "ready" },
            onFailure = { events += "failure:${it}" },
        )

        assertEquals(listOf("focus"), events)
        focusSucceeded()
        assertEquals(listOf("focus", "navigate:$targetUrl"), events)
        navigationSucceeded()
        assertEquals(listOf("focus", "navigate:$targetUrl", "ready"), events)
    }

    @Test
    fun `does not navigate or acknowledge when focus emulation fails`() {
        val events = mutableListOf<String>()

        runWtrFocusEmulationHandshake(
            "http://localhost:8000/test/focus.test.js?wtr-session=one",
            enableFocus = { _, onFailure -> onFailure("unsupported protocol") },
            navigate = { _, _, _ -> events += "navigate" },
            onReady = { events += "ready" },
            onFailure = { events += "failure:${it}" },
        )

        assertEquals(listOf("failure:unsupported protocol"), events)
    }

    @Test
    fun `ignores duplicate protocol callbacks`() {
        val events = mutableListOf<String>()
        lateinit var focusSucceeded: () -> Unit
        lateinit var navigationSucceeded: () -> Unit

        runWtrFocusEmulationHandshake(
            "http://localhost:8000/test/focus.test.js?wtr-session=one",
            enableFocus = { onSuccess, _ -> focusSucceeded = onSuccess },
            navigate = { _, onSuccess, _ ->
                events += "navigate"
                navigationSucceeded = onSuccess
            },
            onReady = { events += "ready" },
            onFailure = { events += "failure:${it}" },
        )

        focusSucceeded()
        focusSucceeded()
        navigationSucceeded()
        navigationSucceeded()

        assertEquals(listOf("navigate", "ready"), events)
    }
}