package com.fahrencel.app

import android.text.format.DateFormat
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** All temperatures are in Celsius; other units are derived for display (see Units). */
data class Hour(
    val time: Long,
    val tempC: Double,
    val precipProb: Int,
    val code: Int,
    val isDay: Boolean,
)

data class Day(
    val time: Long,
    val code: Int,
    val hiC: Double,
    val loC: Double,
    val precipMm: Double,
    val precipProb: Int,
    val gustKmh: Double,
    val uvMax: Double,
    /** Epoch seconds; 0 if unknown. */
    val sunrise: Long = 0L,
    val sunset: Long = 0L,
)

/** Air quality right now. Indices are null where not available. */
data class AirQuality(
    val usAqi: Int?,
    val euAqi: Int?,
    val pm25: Double,
    val pm10: Double,
    val ozone: Double,
    val no2: Double,
    val dust: Double,
    /** Pollen in grains/m³ by plant (Europe and nearby, including Israel). Only plants with data. */
    val pollen: Map<String, Double>,
)

/** Sea conditions, for places near the coast. */
data class Marine(
    val waveM: Double,
    val periodS: Double,
    val seaTempC: Double,
    val maxWaveTodayM: Double,
)

/** Flow of the nearest river (GloFAS model), next several days. */
data class River(
    val todayM3s: Double,
    val peakM3s: Double,
    val peakDay: String,
    val days: List<Pair<String, Double>>,
) {
    val rising: Boolean get() = peakM3s >= todayM3s * 1.5 && peakM3s > todayM3s + 5
}

data class WeatherData(
    val tempC: Double,
    val feelsC: Double,
    val code: Int,
    val isDay: Boolean,
    val windKmh: Double,
    val gustKmh: Double,
    val visibilityM: Double,
    val pm25: Double,
    val dust: Double,
    val condition: Condition,
    val today: Day,
    /** Days after today. */
    val days: List<Day>,
    /** Hourly points starting with the current hour. */
    val hours: List<Hour>,
    val utcOffsetSec: Int,
    val city: String?,
    val area: String?,
    val updatedAtMillis: Long,
    /** Height above sea level in meters (from the forecast; NaN if unknown). */
    val elevationM: Double = Double.NaN,
    val air: AirQuality? = null,
    val marine: Marine? = null,
    val river: River? = null,
    /** 24-hour times (14:05) or 12-hour (2:05 PM), per the settings. */
    val use24h: Boolean = true,
    /** Wind in km/h instead of mph, per the settings. */
    val windInKmh: Boolean = false,
) {
    private val zone: ZoneOffset get() = ZoneOffset.ofTotalSeconds(utcOffsetSec)

    /** "14:00" / "14:05", or "2 PM" / "2:05 PM" (whole hours stay short so they fit narrow columns). */
    fun clock(epochSec: Long): String {
        val t = Instant.ofEpochSecond(epochSec).atOffset(zone)
        return t.format(if (use24h) H24 else if (t.minute == 0) H12_WHOLE else H12)
    }

    fun dayName(epochSec: Long): String =
        Instant.ofEpochSecond(epochSec).atOffset(zone).dayOfWeek
            .getDisplayName(TextStyle.SHORT, Locale.getDefault())

    /**
     * Day and month in numbers, in the phone's own order: 11/25 in the US, 25/11 in Israel,
     * 25.11 in Germany. Worked out each time so a language change shows up right away.
     */
    fun shortDate(epochSec: Long): String {
        val locale = Locale.getDefault()
        val pattern = DateFormat.getBestDateTimePattern(locale, "Md")
        return Instant.ofEpochSecond(epochSec).atOffset(zone).format(DateTimeFormatter.ofPattern(pattern, locale))
    }

    /** "14:05", or "11/25 14:05" once the data is old enough that the time alone would look like today. */
    fun updatedClock(nowMillis: Long = System.currentTimeMillis()): String {
        val t = updatedAtMillis / 1000
        return if (nowMillis - updatedAtMillis > 20 * 3_600_000L) "${shortDate(t)} ${clock(t)}" else clock(t)
    }

    val placeLabel: String? get() = com.fahrencel.app.placeLabel(city, area)

    private companion object {
        val H24: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
        val H12: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
        val H12_WHOLE: DateTimeFormatter = DateTimeFormatter.ofPattern("h a", Locale.US)
    }
}

/** "Nachlaot, Jerusalem" when a neighborhood is known, else just the city. */
fun placeLabel(city: String?, area: String?): String? =
    if (area != null && city != null && area != city) "$area, $city" else city ?: area
