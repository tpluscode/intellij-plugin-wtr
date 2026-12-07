package com.github.tpluscode.wtr

import org.junit.Assert.assertEquals
import org.junit.Test

class WtrNodeInterpreterReferenceTest {
    @Test
    fun `preserves legacy textual interpreter values`() {
        val legacyInterpreter = "/opt/node/bin/node"

        val storedValue = WtrNodeInterpreterReference.toStoredValue(WtrNodeInterpreterReference.create(legacyInterpreter))

        assertEquals(legacyInterpreter, storedValue)
    }

    @Test
    fun `stores project interpreter as an empty reference`() {
        val projectInterpreter = WtrNodeInterpreterReference.create("")

        assertEquals("", WtrNodeInterpreterReference.toStoredValue(projectInterpreter))
    }
}