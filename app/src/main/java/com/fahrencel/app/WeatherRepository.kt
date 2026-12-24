package com.fahrencel.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Decides which places need fresh weather, fetches them and saves the result. */
object WeatherRepository {

    /**
     * Refreshes places whose forecast is at least [minAgeMin] old: every place, or only the ones
     * shown on widgets. Returns how many fetches worked and how many failed.
     */
    suspend fun refresh(ctx: Context, allPlaces: Boolean, minAgeMin: Long): Outcome = withContext(Dispatchers.IO) {
        val wanted = if (allPlaces) {
            (Places.saved(ctx).map { it.id } + Places.HERE).toSet()
        } else {
            PlacedWidgets.ids(ctx).map { WidgetPrefs.placeFor(ctx, it) }.toSet()
        }
        var ok = 0
        var failed = 0
        suspend fun attempt(block: suspend () -> Unit) {
            try {
                block()
                ok++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed++ // keep the old weather and carry on with the other places
            }
        }

        if (Places.HERE in wanted) attempt {
            // No location yet: nothing to fetch, and that's not a failure.
            LocationHelper.resolve(ctx)?.let { (lat, lon) ->
                val moved = WeatherStore.movedSinceFetch(ctx, lat, lon)
                // Only when fetched, so several short moves still add up to a move.
                if (fetchIfOld(ctx, Places.HERE, lat, lon, if (moved) 0 else minAgeMin)) WeatherStore.saveFetchedAt(ctx, lat, lon)
                // Last, so a failed fetch never puts the new place's name on the old place's weather.
                LocationHelper.lookUpPlace(ctx, lat, lon)
            }
        }
        Places.saved(ctx).filter { it.id in wanted }.forEach { p ->
            attempt { fetchIfOld(ctx, p.id, p.lat, p.lon, minAgeMin) }
        }
        Outcome(ok, failed)
    }

    class Outcome(val ok: Int, val failed: Int)

    /** Returns whether a new forecast was fetched. The extras have their own ages, e.g. when Pro was just turned on. */
    private fun fetchIfOld(ctx: Context, placeId: String, lat: Double, lon: Double, minAgeMin: Long): Boolean {
        val old = WeatherStore.forecastAgeMin(ctx, placeId) >= minAgeMin
        if (old) {
            val forecast = OpenMeteo.fetchForecast(lat, lon)
            // Make sure the response is usable before replacing the cached one.
            OpenMeteo.parse(forecast, null, null, null, System.currentTimeMillis())
            WeatherStore.save(ctx, placeId, forecast)
        }

        fun due(kind: String) = extraDue(
            kind, WeatherStore.extraAgeMin(ctx, placeId, kind), WeatherStore.extraIsEmpty(ctx, placeId, kind),
        )
        if (due("air")) WeatherStore.saveExtra(ctx, placeId, "air", OpenMeteo.fetchAir(lat, lon))
        // Sea and river conditions are Pro features, so free users don't use those calls at all.
        if (Pro.isPro(ctx)) {
            if (due("marine")) WeatherStore.saveExtra(ctx, placeId, "marine", OpenMeteo.fetchMarine(lat, lon))
            if (due("flood")) WeatherStore.saveExtra(ctx, placeId, "flood", OpenMeteo.fetchFlood(lat, lon))
        }
        return old
    }

    /**
     * The extras change more slowly than the forecast, so they're fetched less often. Places with
     * no sea or river nearby are only re-checked once a week.
     */
    internal fun extraDue(kind: String, ageMin: Long, foundNothing: Boolean): Boolean = ageMin >= when {
        foundNothing -> 7 * 24 * 60L
        kind == "flood" -> 12 * 60L
        else -> 3 * 60L
    }
}

/** How the last refresh the user asked for is going, so widgets and the app can show it. */
enum class RefreshState { IDLE, UPDATING, OFFLINE, FAILED }

object RefreshStatus {
    private const val PREFS = "refresh"

    fun get(ctx: Context): RefreshState {
        val s = RefreshState.values().firstOrNull { it.name == prefs(ctx).getString("state", null) } ?: RefreshState.IDLE
        // If Android stopped the refresh halfway, don't say "Updating…" forever.
        val old = System.currentTimeMillis() - startedAt(ctx) > 2 * 60_000L
        return if (s == RefreshState.UPDATING && old) RefreshState.IDLE else s
    }

    fun startedAt(ctx: Context): Long = prefs(ctx).getLong("started", 0L)

    fun start(ctx: Context) {
        prefs(ctx).edit().putLong("started", System.currentTimeMillis()).apply()
        set(ctx, if (isOnline(ctx)) RefreshState.UPDATING else RefreshState.OFFLINE)
    }

    /** Does nothing when the user hasn't asked for a refresh, so background runs stay quiet. */
    fun finish(ctx: Context, ok: Boolean) {
        if (prefs(ctx).getString("state", null) in listOf(null, RefreshState.IDLE.name)) return
        set(ctx, if (ok) RefreshState.IDLE else RefreshState.FAILED)
    }

    private fun set(ctx: Context, s: RefreshState) {
        prefs(ctx).edit().putString("state", s.name).apply()
        WeatherStore.changed()
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

fun isOnline(ctx: Context): Boolean {
    val cm = ctx.getSystemService(ConnectivityManager::class.java)
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}
