package com.github.tpluscode.wtr

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class WtrIdeBrowserSessionProcessRegistryTest {
    @Test
    fun `stops only the matching process and ignores duplicate or unknown stops`() {
        val registry = WtrIdeBrowserSessionProcessRegistry<Any>()
        val firstProcess = Any()
        val secondProcess = Any()

        assertTrue(registry.register("session-1", firstProcess))
        assertTrue(registry.register("session-2", secondProcess))
        assertNull(registry.stopSession("unknown-session"))

        assertSame(firstProcess, registry.stopSession("session-1"))
        assertNull(registry.stopSession("session-1"))
        assertFalse(registry.isActive("session-1", firstProcess))
        assertTrue(registry.isActive("session-2", secondProcess))
    }

    @Test
    fun `stop arriving before process startup prevents a late browser from remaining open`() {
        val registry = WtrIdeBrowserSessionProcessRegistry<Any>()
        val process = Any()

        assertNull(registry.stopSession("session-1"))
        assertFalse(registry.register("session-1", process))
        assertFalse(registry.isActive("session-1", process))
    }

    @Test
    fun `run disposal rejects late registrations`() {
        val registry = WtrIdeBrowserSessionProcessRegistry<Any>()
        val process = Any()
        assertTrue(registry.register("session-1", process))

        registry.dispose()

        assertFalse(registry.isActive("session-1", process))
        assertFalse(registry.register("session-2", Any()))
    }
}