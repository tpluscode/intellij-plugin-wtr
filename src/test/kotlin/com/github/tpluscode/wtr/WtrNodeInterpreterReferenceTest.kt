package com.github.tpluscode.wtr

import org.junit.Assert.assertEquals
import org.junit.Test

class WtrNodeInterpreterReferenceTest {
    @Test
    fun `preserves explicit executable paths`() {
        assertEquals("/opt/node/bin/node", WtrNodeInterpreterReference.resolveLocalExecutable("/opt/node/bin/node"))
    }

    @Test
    fun `uses node from path when no executable is configured`() {
        assertEquals("node", WtrNodeInterpreterReference.resolveLocalExecutable(""))
        assertEquals("node", WtrNodeInterpreterReference.resolveLocalExecutable("  "))
    }
}