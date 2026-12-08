package com.github.tpluscode.wtr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WtrDebugWarningParserTest {
    @Test
    fun `finds fragmented warning and reports it only once`() {
        val parser = WtrDebugWarningParser()

        assertNull(parser.accept("WTR_IDE_DEBUG_WARN"))
        assertEquals("esbuild target auto may shift breakpoints", parser.accept("ING: esbuild target auto may shift breakpoints\r\n"))
        assertNull(parser.accept("WTR_IDE_DEBUG_WARNING: duplicate warning\n"))
    }

    @Test
    fun `ignores unrelated output and strips terminal colors`() {
        val parser = WtrDebugWarningParser()

        assertNull(parser.accept("WTR says all good\n"))
        assertEquals("target is auto", parser.accept("\u001B[33mWTR_IDE_DEBUG_WARNING: target is auto\u001B[39m\n"))
    }
}