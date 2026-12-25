package com.fahrencel.app

import android.content.Context
import android.location.Location
import android.text.format.DateFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.TimeZone
import kotlin.math.abs

/** Stores the raw API responses per place so widgets can draw instantly and offline. */
object WeatherStore {
    private const val PREFS = "weather"

    private val _version = MutableStateFlow(0)

    /** Goes up whenever anything the app's screens show has changed, so they know to re-read it. */
    val version: StateFlow<Int> = _version

    fun changed() = _version.update { it + 1 }

    // "My location" keeps the original keys so older saved data still loads.
    private fun key(base: String, placeId: String) = if (placeId == Places.HERE) base else "${base}_$placeId"

    fun save(ctx: Context, placeId: String, forecast: String) {
        prefs(ctx).edit()
            .putString(key("forecast", placeId), forecast)
            .putLong(key("updated", placeId), System.currentTimeMillis())
            .apply()
        changed()
    }

    /** Saves air / marine / flood data. An empty body means "none here"; null means the fetch failed. */
    fun saveExtra(ctx: Context, placeId: String, kind: String, body: String?) {
        if (body == null) return
        prefs(ctx).edit()
            .putString(key(kind, placeId), body)
            .putLong(key("${kind}_t", placeId), System.currentTimeMillis())
            .apply()
        changed()
    }

    /** Minutes since the forecast was last fetched. */
    fun forecastAgeMin(ctx: Context, placeId: String): Long = ageMin(prefs(ctx).getLong(key("updated", placeId), 0L))

    private fun ageMin(t: Long): Long = if (t == 0L) Long.MAX_VALUE else (System.currentTimeMillis() - t) / 60_000

    /** Minutes since [kind] was last fetched, and whether that fetch found nothing. */
    fun extraAgeMin(ctx: Context, placeId: String, kind: String): Long =
        ageMin(prefs(ctx).getLong(key("${kind}_t", placeId), 0L))

    fun extraIsEmpty(ctx: Context, placeId: String, kind: String): Boolean =
        prefs(ctx).getString(key(kind, placeId), null)?.isEmpty() == true

    fun load(ctx: Context, placeId: String = Places.HERE): WeatherData? {
        val p = prefs(ctx)
        // Older versions saved Jerusalem's weather here when the location was unknown; hide it.
        if (placeId == Places.HERE && loadLocation(ctx) == null) return null
        val forecast = p.getString(key("forecast", placeId), null) ?: return null
        val (city, area) = if (placeId == Places.HERE) {
            p.getString("city", null) to p.getString("area", null)
        } else {
            (Places.saved(ctx).firstOrNull { it.id == placeId }?.name) to null
        }
        return try {
            OpenMeteo.parse(
                forecast = forecast,
                air = p.getString(key("air", placeId), null),
                city = city,
                area = area,
                updatedAtMillis = p.getLong(key("updated", placeId), 0L),
                // Sea and river data (and their warnings) only with Pro.
                marine = if (Pro.isPro(ctx)) p.getString(key("marine", placeId), null) else null,
                flood = if (Pro.isPro(ctx)) p.getString(key("flood", placeId), null) else null,
                use24h = AppPrefs.use24h(ctx),
            ).copy(windInKmh = AppPrefs.windInKmh(ctx))
        } catch (e: Exception) {
            null
        }
    }

    fun delete(ctx: Context, placeId: String) {
        if (placeId == Places.HERE) return
        remove(ctx, placeId, listOf("forecast", "updated") + EXTRAS.flatMap { listOf(it, "${it}_t") })
    }

    private fun remove(ctx: Context, placeId: String, names: List<String>) {
        val e = prefs(ctx).edit()
        names.forEach { e.remove(key(it, placeId)) }
        e.apply()
        changed()
    }

    /**
     * Call before fetching "My location". True if the phone is somewhere new (about 5 km or more)
     * since the last fetch; the old place's air, sea and river data is dropped.
     */
    fun movedSinceFetch(ctx: Context, lat: Double, lon: Double): Boolean {
        val (oldLat, oldLon) = prefs(ctx).getString("fetchedAt", null)?.split(",")
            ?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 2 } ?: return true
        val moved = abs(oldLat - lat) > 0.05 || abs(oldLon - lon) > 0.05
        if (moved) remove(ctx, Places.HERE, EXTRAS.flatMap { listOf(it, "${it}_t") })
        return moved
    }

    fun saveFetchedAt(ctx: Context, lat: Double, lon: Double) {
        prefs(ctx).edit().putString("fetchedAt", "$lat,$lon").apply()
    }

    /** Kinds saved with [saveExtra]; a new kind added here is also cleaned up by [delete]. */
    private val EXTRAS = listOf("air", "marine", "flood")

    /** "Nachlaot, Jerusalem" for the phone's location, if known. */
    fun hereLabel(ctx: Context): String? {
        val p = prefs(ctx)
        return placeLabel(p.getString("city", null), p.getString("area", null))
    }

    fun saveLocation(ctx: Context, loc: Location) {
        val e = prefs(ctx).edit().putString("lat", loc.latitude.toString()).putString("lon", loc.longitude.toString())
        // An older position may be from before a trip, so it says nothing about the current time zone.
        if (System.currentTimeMillis() - loc.time < 3_600_000L) e.putString("locationZone", TimeZone.getDefault().id)
        e.apply()
    }

    /**
     * True if the phone changed time zone since it last told us where it is, so "My location" is
     * probably the old city. Android only gives apps a new position while they're open.
     */
    fun locationOutdated(ctx: Context): Boolean =
        prefs(ctx).getString("locationZone", null)?.let { it != TimeZone.getDefault().id } ?: false

    fun loadLocation(ctx: Context): Pair<Double, Double>? {
        val p = prefs(ctx)
        val lat = p.getString("lat", null)?.toDoubleOrNull() ?: return null
        val lon = p.getString("lon", null)?.toDoubleOrNull() ?: return null
        return lat to lon
    }

    /** Place name cached per ~1 km grid square, so we don't geocode on every refresh. */
    fun cachedPlace(ctx: Context, key: String): Pair<String?, String?>? {
        val p = prefs(ctx)
        if (p.getString("placeKey", null) != key) return null
        return p.getString("city", null) to p.getString("area", null)
    }

    fun savePlace(ctx: Context, key: String, city: String?, area: String?) {
        prefs(ctx).edit()
            .putString("placeKey", key)
            .putString("city", city)
            .putString("area", area)
            .apply()
        changed()
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** How times are written. */
enum class ClockStyle(val label: String) { PHONE("Same as phone"), H12("12-hour"), H24("24-hour") }

/** User settings. */
object AppPrefs {
    private const val PREFS = "settings"

    fun kelvin(ctx: Context): Boolean = prefs(ctx).getBoolean("kelvin", false)

    fun setKelvin(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("kelvin", on).apply()
        WeatherStore.changed()
    }

    fun clock(ctx: Context): ClockStyle =
        ClockStyle.values().firstOrNull { it.name == prefs(ctx).getString("clock", null) } ?: ClockStyle.PHONE

    fun setClock(ctx: Context, c: ClockStyle) {
        prefs(ctx).edit().putString("clock", c.name).apply()
        WeatherStore.changed()
    }

    /** Wind in km/h instead of mph. */
    fun windInKmh(ctx: Context): Boolean = prefs(ctx).getBoolean("wind_kmh", false)

    fun setWindInKmh(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("wind_kmh", on).apply()
        WeatherStore.changed()
    }

    fun use24h(ctx: Context): Boolean = when (clock(ctx)) {
        ClockStyle.PHONE -> DateFormat.is24HourFormat(ctx)
        ClockStyle.H12 -> false
        ClockStyle.H24 -> true
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
