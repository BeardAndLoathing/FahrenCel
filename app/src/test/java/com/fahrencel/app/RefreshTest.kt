package com.fahrencel.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshTest {
    private val hour = 3_600_000L
    private val now = 1_000 * hour

    private fun note(state: RefreshState, ageHours: Long?, startedAt: Long = now) =
        Note.of(state, startedAt, ageHours?.let { now - it * hour }, now)?.text

    @Test
    fun freshWeatherHasNoNote() = assertNull(note(RefreshState.IDLE, 2))

    @Test
    fun oldWeatherSaysSo() {
        assertEquals("3 hours old", note(RefreshState.IDLE, 3))
        assertEquals("2 days old", note(RefreshState.IDLE, 50))
    }

    @Test
    fun refreshProgressShows() {
        assertEquals("Updating…", note(RefreshState.UPDATING, 5))
        assertEquals("No internet", note(RefreshState.OFFLINE, null))
        assertEquals("Offline, 5h old", note(RefreshState.OFFLINE, 5))
        assertEquals("Offline, 2d old", note(RefreshState.OFFLINE, 50))
        assertEquals("Not updated", note(RefreshState.FAILED, 1))
        // This place did update; a different one failed.
        assertNull(note(RefreshState.FAILED, 0, startedAt = now - 1_000))
    }

    @Test
    fun aTripAsksToOpenTheApp() {
        assertEquals("Moved? Open app", Note.of(RefreshState.IDLE, now, now, now, moved = true)?.text)
        assertEquals("Updating…", Note.of(RefreshState.UPDATING, now, now, now, moved = true)?.text)
    }

    @Test
    fun extrasAreFetchedLessOften() {
        assertFalse(WeatherRepository.extraDue("air", 170, false))
        assertTrue(WeatherRepository.extraDue("air", 180, false))
        assertFalse(WeatherRepository.extraDue("flood", 180, false))
        assertFalse(WeatherRepository.extraDue("marine", 6 * 24 * 60, foundNothing = true))
        assertTrue(WeatherRepository.extraDue("marine", 7 * 24 * 60, foundNothing = true))
    }

    @Test
    fun restoredWidgetsKeepTheirSettingsEvenWhenIdsOverlap() {
        val saved = mapOf("place_5" to "miami", "place_6" to "oslo", "pending_edit" to 5)
        val moved = movedWidgetKeys(saved, listOf("place_"), intArrayOf(5, 6), intArrayOf(6, 7))
        assertEquals(mapOf("place_5" to null, "place_6" to "miami", "place_7" to "oslo"), moved)
    }

    @Test
    fun sharedStyleChangesSkipWidgetsWithTheirOwnDesign() {
        val shared = WidgetStyle(font = FontChoice.LIGHT)
        val mono = WidgetStyle(font = FontChoice.MONO)
        // 1 has its own style, 2 only its own look (from an older version), 3 uses the shared design.
        val kept = ownStyles(listOf(1, 2, 3), shared, styleOf = { if (it == 1) mono else null }, hasOwnLook = { it == 2 })
        assertEquals(mapOf(1 to mono, 2 to shared), kept)
    }
}
