package com.github.tpluscode.wtr

import java.util.concurrent.atomic.AtomicInteger

internal fun wtrIdeBrowserInitialUrl(targetUrl: String, emulateBrowserFocus: Boolean): String =
    if (emulateBrowserFocus) "about:blank" else targetUrl

internal fun runWtrFocusEmulationHandshake(
    targetUrl: String,
    enableFocus: (onSuccess: () -> Unit, onFailure: (String) -> Unit) -> Unit,
    navigate: (url: String, onSuccess: () -> Unit, onFailure: (String) -> Unit) -> Unit,
    onReady: () -> Unit,
    onFailure: (String) -> Unit,
) {
    val state = AtomicInteger(FOCUS_PENDING)

    fun fail(message: String) {
        while (true) {
            val current = state.get()
            if (current == COMPLETE) return
            if (state.compareAndSet(current, COMPLETE)) {
                onFailure(message)
                return
            }
        }
    }

    try {
        enableFocus(
            {
                if (!state.compareAndSet(FOCUS_PENDING, NAVIGATION_PENDING)) return@enableFocus
                try {
                    navigate(
                        targetUrl,
                        {
                            if (state.compareAndSet(NAVIGATION_PENDING, COMPLETE)) onReady()
                        },
                        ::fail,
                    )
                } catch (exception: Exception) {
                    fail(exception.message ?: "WTR session navigation failed")
                }
            },
            ::fail,
        )
    } catch (exception: Exception) {
        fail(exception.message ?: "Chrome focus emulation failed")
    }
}

private const val FOCUS_PENDING = 0
private const val NAVIGATION_PENDING = 1
private const val COMPLETE = 2