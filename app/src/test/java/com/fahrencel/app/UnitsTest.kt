package com.fahrencel.app

import org.junit.Assert.assertEquals
import org.junit.Test

class UnitsTest {
    @Test
    fun knownTemperatures() {
        assertEquals("32°F · 0°C", Units.both(0.0))
        assertEquals("212°F · 100°C", Units.both(100.0))
        assertEquals("-40°F · -40°C", Units.both(-40.0))
        assertEquals("273 K", Units.k(0.0))
    }

    @Test
    fun fahrenheitComesFromTheExactCelsius() {
        // 21.4 °C is 70.52 °F. Converting the rounded 21 °C would wrongly give 70.
        assertEquals("71°F · 21°C", Units.both(21.4))
    }

    @Test
    fun orderChangesButBothUnitsStay() {
        assertEquals("10°C" to "50°F", Units.pair(10.0, cFirst = true))
        assertEquals("50°F" to "10°C", Units.pair(10.0, cFirst = false))
        assertEquals("68/50°F" to "20/10°C", Units.hiLoPair(20.0, 10.0, cFirst = false))
    }

    @Test
    fun windShowsOnlyThePickedUnit() {
        assertEquals("62 mph", Units.wind(100.0, inKmh = false))
        assertEquals("100 km/h", Units.wind(100.0, inKmh = true))
    }

    @Test
    fun missingValueIsADash() = assertEquals("–°F · –°C", Units.both(Double.NaN))
}
