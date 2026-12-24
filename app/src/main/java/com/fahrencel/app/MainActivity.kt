package com.fahrencel.app

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MainActivity : ComponentActivity() {

    private val askLocation = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshWithLocation(minAgeMin = 1) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                DualWeatherApp(onRefresh = { refreshWithLocation(minAgeMin = 1) })
            }
        }

        // Ask once per fresh start, not again when the screen rotates.
        if (savedInstanceState == null && !LocationHelper.hasPermission(this)) {
            askLocation.launch(
                arrayOf(
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                )
            )
        }
    }

    /**
     * Runs on every open: fresh start, coming back to the app, and after Android closed it in
     * the background. Rotating the screen also lands here, so skip it if we just refreshed.
     */
    override fun onStart() {
        super.onStart()
        WeatherScheduler.schedulePeriodic(this)
        lifecycleScope.launch(Dispatchers.IO) { PhotoStore.deleteUnused(applicationContext) }
        // Also right after location was allowed in the phone's settings, or after a trip.
        val needsPlace = LocationHelper.hasPermission(this) &&
            (WeatherStore.loadLocation(this) == null || WeatherStore.locationOutdated(this))
        if (needsPlace || System.currentTimeMillis() - lastRefreshMillis > 10 * 60_000L) refreshWithLocation(minAgeMin = 10)
    }

    /** Takes a fresh location while the app is open, then refreshes the weather. */
    private fun refreshWithLocation(minAgeMin: Long) {
        lastRefreshMillis = System.currentTimeMillis()
        val ctx = applicationContext
        // Not tied to this screen, so rotating the phone doesn't cancel it.
        AppScope.launch {
            RefreshStatus.start(ctx) // show "Updating…" right away; finding the location can take a while
            withTimeoutOrNull(10_000) { LocationHelper.updateFromDevice(ctx) }
            WeatherScheduler.refreshNow(ctx, allPlaces = true, minAgeMin = minAgeMin)
        }
    }

    private companion object {
        // Lives as long as the app's process, so it survives rotation but resets after Android closes the app.
        var lastRefreshMillis = 0L
    }
}
