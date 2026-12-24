package com.fahrencel.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherParseTest {
    private val day = 86_400L
    private val base = 1_699_920_000L // 2023-11-14 00:00 UTC
    private val now = base + day + 3_600 // 01:00 on the second day

    /** A minimal Open-Meteo reply: 3 days, 30 hours starting at the second day's midnight. */
    private fun forecast(highs: List<Double>, hourTemps: List<Any>): String {
        val days = 3
        fun arr(n: Int, f: (Int) -> Any) = JSONArray((0 until n).map(f))
        val hours = hourTemps.size
        return JSONObject()
            .put("utc_offset_seconds", 0)
            .put("current", JSONObject().put("temperature_2m", 20.0).put("weather_code", 0).put("is_day", 1))
            .put("hourly", JSONObject()
                .put("time", arr(hours) { base + day + it * 3_600L })
                .put("temperature_2m", JSONArray(hourTemps))
                .put("precipitation_probability", arr(hours) { 0 })
                .put("weather_code", arr(hours) { 0 })
                .put("is_day", arr(hours) { 1 }))
            .put("daily", JSONObject()
                .put("time", arr(days) { base + it * day })
                .put("weather_code", arr(days) { 0 })
                .put("temperature_2m_max", JSONArray(highs))
                .put("temperature_2m_min", arr(days) { 10.0 })
                .put("precipitation_sum", arr(days) { 0.0 })
                .put("precipitation_probability_max", arr(days) { 0 })
                .put("wind_gusts_10m_max", arr(days) { 0.0 })
                .put("uv_index_max", arr(days) { 0.0 }))
            .toString()
    }

    private fun parse(json: String) = OpenMeteo.parse(json, null, null, null, now * 1000, nowSec = now)

    @Test
    fun oldWeatherUsesTheForecastForThisHour() {
        val json = forecast(listOf(25.0, 26.0, 27.0), List(30) { it.toDouble() }) // "current" says 20
        fun tempWhenOld(hours: Int) =
            OpenMeteo.parse(json, null, null, null, (now - hours * 3_600L) * 1000, nowSec = now).tempC
        assertEquals(20.0, tempWhenOld(1), 0.0)
        assertEquals(1.0, tempWhenOld(10), 0.0) // it's 01:00
    }

    @Test
    fun picksTodayAndCurrentHourFromAnOlderForecast() {
        val d = parse(forecast(listOf(25.0, 26.0, 41.0), List(30) { 20.0 }))
        assertEquals(base + day, d.today.time)
        assertEquals(listOf(base + 2 * day), d.days.map { it.time })
        assertEquals(now, d.hours.first().time)
    }

    @Test
    fun warnsAboutHeatTomorrow() {
        val alert = Alerts.compute(parse(forecast(listOf(25.0, 26.0, 41.0), List(30) { 20.0 })))
        assertNotNull(alert)
        assertEquals(AlertLevel.DANGER, alert!!.level)
        assertTrue(alert.text, alert.text.startsWith("Severe heat tomorrow"))
    }

    @Test
    fun freezingLowIgnoresMissingHours() {
        val temps: List<Any> = List(30) { if (it == 3) JSONObject.NULL else if (it == 5) -2.0 else 4.0 }
        val alert = Alerts.compute(parse(forecast(listOf(5.0, 5.0, 5.0), temps)))
        assertTrue(alert!!.text, alert.text.startsWith("Freezing"))
        assertFalse(alert.text, alert.text.contains("–"))
    }

    @Test
    fun recentUpdateShowsTimeOnly() {
        val d = parse(forecast(listOf(25.0, 26.0, 27.0), List(30) { 20.0 }))
        assertEquals("01:00", d.updatedClock(nowMillis = now * 1000 + 60_000))
    }

    @Test
    fun twelveHourClock() {
        val d = parse(forecast(listOf(25.0, 26.0, 27.0), List(30) { 20.0 })).copy(use24h = false)
        assertEquals("1 AM", d.clock(now))
        assertEquals("2:05 PM", d.clock(base + 14 * 3_600 + 300))
        assertEquals("12 PM", d.clock(base + 12 * 3_600))
    }

    @Test
    fun inlandSeaReplyCountsAsNoSea() {
        val inland = """{"current":{"wave_height":null,"wave_period":null,"sea_surface_temperature":null},"daily":{"wave_height_max":[null]}}"""
        assertNull(OpenMeteo.parseMarine(inland))
        assertNotNull(OpenMeteo.parseMarine(inland.replaceFirst("null", "1.2")))
    }
}
