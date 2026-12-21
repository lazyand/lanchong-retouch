package com.lanchong.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslatePolicyTest {
    @Test fun storedBooleanRespected() {
        assertTrue(TranslatePolicy.fromStored(true))
        assertFalse(TranslatePolicy.fromStored(false))
    }

    @Test fun missingOrBadValueFallsBackToOn() {
        assertTrue(TranslatePolicy.fromStored(null))
        assertTrue(TranslatePolicy.fromStored("false"))
        assertTrue(TranslatePolicy.fromStored(0))
        assertTrue(TranslatePolicy.DEFAULT_ENABLED)
    }

    @Test fun offSkipsTranslation() {
        assertFalse(TranslatePolicy.shouldTranslate(false, "analysis"))
        assertTrue(TranslatePolicy.shouldTranslate(true, "analysis"))
        assertFalse(TranslatePolicy.shouldTranslate(true, "  "))
    }

    @Test fun stageTextHidesChunkCount() {
        assertEquals("翻译分析中…", TranslatePolicy.STAGE_TEXT)
        assertFalse(TranslatePolicy.STAGE_TEXT.any { it.isDigit() || it == '/' })
    }
}
