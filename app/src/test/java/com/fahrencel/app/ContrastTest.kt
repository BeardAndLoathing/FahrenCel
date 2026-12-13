package com.fahrencel.app

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.min

class ContrastTest {
    private val pink = Color(0xFFFD6265) // average of a coral-to-pink look like the Tucson widget
    private val midnight = Color(0xFF1B1F2A)
    private val onPink = ThemeColors(Color.White, Color.White, darkText = false, naturalIcons = true, bg = pink)

    /** Best contrast we can ask for on [bg]: [min], or 90% of plain white if white can't reach it. */
    private fun goal(min: Float, bg: Color) = min(min, contrast(Color.White, bg) * 0.9f)

    @Test
    fun coldTealTemperatureBecomesReadableOnPink() {
        val teal = Color(0xFF60BED0) // 6 °C as it was drawn on light-text looks
        assertTrue(contrast(teal, pink) < goal(3f, pink))
        val fixed = readableOn(teal, pink, Color.White, 3f)
        assertTrue(contrast(fixed, pink) >= goal(3f, pink))
        assertNotEquals(Color.White, fixed) // keeps a hint of its color
    }

    @Test
    fun warningOnPinkGetsReadableTextAndNeutralPill() {
        assertTrue(contrast(onPink.warn, pink) >= goal(4.5f, pink))
        assertEquals(Color.Black.copy(alpha = 0.22f), onPink.warnBg)
    }

    @Test
    fun midnightLooksUnchanged() {
        val onMidnight = ThemeColors(Color.White, Color.White, darkText = false, naturalIcons = true, bg = midnight)
        assertEquals(Color(0xFFFFB74D), onMidnight.warn)
        assertEquals(Color(0xFFFFB74D).copy(alpha = 0.18f), onMidnight.warnBg)
        assertEquals(Color(0xFF90CAF9), onMidnight.info)
    }
}
