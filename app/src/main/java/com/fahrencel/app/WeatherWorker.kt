package com.fahrencel.app

import android.content.Context
import android.os.SystemClock
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.delay
import java.util.concurrent.TimeUnit

/** Refreshes weather in the background, then redraws the widgets. */
class WeatherWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val began = SystemClock.elapsedRealtime()
        if (inputData.getBoolean(KEY_HOURLY, false) && !isOnline(ctx)) {
            // Redraw anyway so old weather gets marked as old, and catch up once there's a connection.
            WidgetUpdater.refreshAll(ctx)
            WeatherScheduler.refreshIfOld(ctx)
            return Result.success()
        }
        val result = WeatherRepository.refresh(
            ctx,
            allPlaces = inputData.getBoolean(KEY_ALL, false),
            minAgeMin = inputData.getLong(KEY_MIN_AGE, WeatherScheduler.QUIET_MIN_AGE),
        )
        if (RefreshStatus.get(ctx) == RefreshState.UPDATING) {
            // Often done in a blink; keep "Updating…" up long enough to be seen. Counted
            // from here, not from the tap, because the first redraw can take a second itself.
            delay(1_500 - (SystemClock.elapsedRealtime() - began))
        }
        RefreshStatus.finish(ctx, ok = result.failed == 0)
        WidgetUpdater.refreshAll(ctx)
        return when {
            result.failed == 0 || result.ok > 0 -> Result.success()
            runAttemptCount < 3 -> Result.retry()
            else -> Result.failure() // the next hourly run tries again
        }
    }
}

private const val KEY_HOURLY = "hourly"
private const val KEY_ALL = "all"
private const val KEY_MIN_AGE = "min_age"

object WeatherScheduler {
    private const val PERIODIC = "weather_periodic"
    private const val NOW = "weather_now"
    private const val QUIET = "weather_quiet"

    /** Background runs skip places fetched in the last half hour, e.g. by a tap. */
    const val QUIET_MIN_AGE = 30L

    /** Hourly refresh of the places on widgets. Not needed, and stopped, when there are no widgets. */
    fun schedulePeriodic(ctx: Context) {
        if (PlacedWidgets.ids(ctx).isEmpty()) return cancel(ctx)
        // No network condition: an offline run still has to mark old weather as old.
        val req = PeriodicWorkRequestBuilder<WeatherWorker>(1, TimeUnit.HOURS)
            .setInputData(workDataOf(KEY_HOURLY to true))
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    /** The user asked for fresh weather: shows "Updating…" until it's done. */
    suspend fun refreshNow(ctx: Context, allPlaces: Boolean, minAgeMin: Long = 1) {
        RefreshStatus.start(ctx)
        if (!allPlaces) WidgetUpdater.refreshAll(ctx)
        enqueue(ctx, NOW, allPlaces, minAgeMin)
    }

    /** Quietly fetches weather for widgets whose place has none, or only old weather. */
    fun refreshIfOld(ctx: Context) {
        val old = PlacedWidgets.ids(ctx).any { WeatherStore.forecastAgeMin(ctx, WidgetPrefs.placeFor(ctx, it)) >= QUIET_MIN_AGE }
        if (old) enqueue(ctx, QUIET, allPlaces = false, QUIET_MIN_AGE)
    }

    private fun enqueue(ctx: Context, name: String, allPlaces: Boolean, minAgeMin: Long) {
        val req = OneTimeWorkRequestBuilder<WeatherWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf(KEY_ALL to allPlaces, KEY_MIN_AGE to minAgeMin))
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, req)
    }

    fun cancel(ctx: Context) {
        WorkManager.getInstance(ctx).cancelUniqueWork(PERIODIC)
    }
}
