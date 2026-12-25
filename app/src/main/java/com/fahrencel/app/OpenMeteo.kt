package com.fahrencel.app

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** Fetches from Open-Meteo and turns its replies into [WeatherData]. */
object OpenMeteo {

    /** Raw forecast JSON from Open-Meteo (blocking). */
    fun fetchForecast(lat: Double, lon: Double): String = httpGet(
        "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,apparent_temperature,weather_code,is_day," +
            "wind_speed_10m,wind_gusts_10m" +
            "&hourly=temperature_2m,apparent_temperature,precipitation_probability,weather_code,is_day,visibility" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum," +
            "precipitation_probability_max,wind_gusts_10m_max,uv_index_max,sunrise,sunset" +
            "&timezone=auto&timeformat=unixtime&forecast_days=7"
    )

    /** Current air quality and pollen. Optional: null on any failure. */
    fun fetchAir(lat: Double, lon: Double): String? = try {
        httpGet(
            "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon" +
                "&current=us_aqi,european_aqi,pm2_5,pm10,ozone,nitrogen_dioxide,dust," +
                "alder_pollen,birch_pollen,grass_pollen,mugwort_pollen,olive_pollen,ragweed_pollen" +
                "&timezone=auto"
        )
    } catch (e: Exception) {
        null
    }

    /** Waves and sea temperature. Returns "" when the place isn't near the sea, null on failure. */
    fun fetchMarine(lat: Double, lon: Double): String? = try {
        val body = httpGet(
            "https://marine-api.open-meteo.com/v1/marine?latitude=$lat&longitude=$lon" +
                "&current=wave_height,wave_period,sea_surface_temperature" +
                "&daily=wave_height_max&timezone=auto&forecast_days=1"
        )
        // Inland places get a normal reply full of nulls.
        if (parseMarine(body) == null) "" else body
    } catch (e: IOException) {
        // Some places with no sea data get a 400. Other errors (e.g. 429) are failures.
        if (e.message in NO_DATA) "" else null
    } catch (e: Exception) {
        null
    }

    /** Nearest river's flow for the next week. "" when there's no river data, null on failure. */
    fun fetchFlood(lat: Double, lon: Double): String? = try {
        httpGet(
            "https://flood-api.open-meteo.com/v1/flood?latitude=$lat&longitude=$lon" +
                "&daily=river_discharge&forecast_days=7"
        )
    } catch (e: IOException) {
        if (e.message in NO_DATA) "" else null
    } catch (e: Exception) {
        null
    }

    /** Replies that mean "no data for this place", as opposed to a failed request. */
    private val NO_DATA = setOf("HTTP 400", "HTTP 404")

    fun httpGet(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 15_000
        try {
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    fun parse(
        forecast: String,
        air: String?,
        city: String?,
        area: String?,
        updatedAtMillis: Long,
        nowSec: Long = System.currentTimeMillis() / 1000,
        marine: String? = null,
        flood: String? = null,
        use24h: Boolean = true,
    ): WeatherData {
        val root = JSONObject(forecast)
        val offset = root.optInt("utc_offset_seconds", 0)
        val cur = root.getJSONObject("current")

        // Hourly
        val h = root.getJSONObject("hourly")
        val hTime = h.getJSONArray("time")
        val hTemp = h.getJSONArray("temperature_2m")
        val hProb = h.getJSONArray("precipitation_probability")
        val hCode = h.getJSONArray("weather_code")
        val hDay = h.getJSONArray("is_day")
        val hVis = h.optJSONArray("visibility")
        val firstHour = (0 until hTime.length()).firstOrNull { hTime.getLong(it) > nowSec - 3600 } ?: 0
        val hours = (firstHour until hTime.length()).take(25).map { i ->
            Hour(
                time = hTime.getLong(i),
                tempC = hTemp.optDouble(i, Double.NaN),
                precipProb = hProb.optInt(i, 0),
                code = hCode.optInt(i, 0),
                isDay = hDay.optInt(i, 1) == 1,
            )
        }
        val visibility = hVis?.optDouble(firstHour, Double.NaN) ?: Double.NaN

        // Daily
        val d = root.getJSONObject("daily")
        val dTime = d.getJSONArray("time")
        val allDays = (0 until dTime.length()).map { i ->
            Day(
                time = dTime.getLong(i),
                code = d.getJSONArray("weather_code").optInt(i, 0),
                hiC = d.getJSONArray("temperature_2m_max").optDouble(i, Double.NaN),
                loC = d.getJSONArray("temperature_2m_min").optDouble(i, Double.NaN),
                precipMm = d.getJSONArray("precipitation_sum").optDouble(i, 0.0),
                precipProb = d.getJSONArray("precipitation_probability_max").optInt(i, 0),
                gustKmh = d.getJSONArray("wind_gusts_10m_max").optDouble(i, 0.0),
                uvMax = d.getJSONArray("uv_index_max").optDouble(i, 0.0),
                sunrise = d.optJSONArray("sunrise")?.optLong(i, 0L) ?: 0L,
                sunset = d.optJSONArray("sunset")?.optLong(i, 0L) ?: 0L,
            )
        }

        // Daily times are local midnights; the last one already started is today, even in an old cached forecast.
        val todayIdx = allDays.indexOfLast { it.time <= nowSec }.coerceAtLeast(0)

        // After hours without internet, "current" is long past. The forecast for this hour is closer to the truth.
        val ageSec = nowSec - updatedAtMillis / 1000
        val hourNow = hours.firstOrNull()?.takeIf { ageSec > 2 * 3600 && nowSec - it.time in 0 until 3600 && !it.tempC.isNaN() }
        val extrasTooOld = ageSec > 12 * 3600

        // Air quality (optional)
        val airQ = try {
            if (extrasTooOld) null else parseAir(air)
        } catch (e: Exception) {
            null
        }
        val pm25 = airQ?.pm25 ?: Double.NaN
        val dust = airQ?.dust ?: Double.NaN

        val tempC = hourNow?.tempC ?: cur.getDouble("temperature_2m")
        val feelsC = if (hourNow != null) {
            h.optJSONArray("apparent_temperature")?.optDouble(firstHour, tempC) ?: tempC
        } else {
            cur.optDouble("apparent_temperature", tempC)
        }
        val code = hourNow?.code ?: cur.optInt("weather_code", 0)
        val isDay = hourNow?.isDay ?: (cur.optInt("is_day", 1) == 1)
        val wind = if (hourNow != null) 0.0 else cur.optDouble("wind_speed_10m", 0.0)
        val gust = if (hourNow != null) 0.0 else cur.optDouble("wind_gusts_10m", 0.0)

        return WeatherData(
            tempC = tempC,
            feelsC = feelsC,
            code = code,
            isDay = isDay,
            windKmh = wind,
            gustKmh = gust,
            visibilityM = visibility,
            pm25 = pm25,
            dust = dust,
            condition = Condition.current(code, isDay, wind, gust, visibility, pm25, dust),
            today = allDays[todayIdx],
            days = allDays.drop(todayIdx + 1),
            hours = hours,
            utcOffsetSec = offset,
            city = city,
            area = area,
            updatedAtMillis = updatedAtMillis,
            elevationM = root.optDouble("elevation", Double.NaN),
            air = airQ,
            marine = try { if (extrasTooOld) null else parseMarine(marine) } catch (e: Exception) { null },
            river = try { parseRiver(flood) } catch (e: Exception) { null },
            use24h = use24h,
        )
    }

    private fun JSONObject.num(key: String): Double = optDouble(key, Double.NaN)

    private fun parseAir(air: String?): AirQuality? {
        if (air.isNullOrEmpty()) return null
        val c = JSONObject(air).optJSONObject("current") ?: return null
        val pollen = listOf("olive", "grass", "birch", "alder", "mugwort", "ragweed")
            .mapNotNull { k -> c.num("${k}_pollen").takeIf { !it.isNaN() }?.let { k to it } }
            .toMap()
        return AirQuality(
            usAqi = c.num("us_aqi").takeIf { !it.isNaN() }?.let { Math.round(it).toInt() },
            euAqi = c.num("european_aqi").takeIf { !it.isNaN() }?.let { Math.round(it).toInt() },
            pm25 = c.num("pm2_5"),
            pm10 = c.num("pm10"),
            ozone = c.num("ozone"),
            no2 = c.num("nitrogen_dioxide"),
            dust = c.num("dust"),
            pollen = pollen,
        )
    }

    internal fun parseMarine(body: String?): Marine? {
        if (body.isNullOrEmpty()) return null
        val o = JSONObject(body)
        val c = o.optJSONObject("current") ?: return null
        val wave = c.num("wave_height")
        val sst = c.num("sea_surface_temperature")
        if (wave.isNaN() && sst.isNaN()) return null // inland
        val maxToday = o.optJSONObject("daily")?.optJSONArray("wave_height_max")?.optDouble(0, Double.NaN) ?: Double.NaN
        return Marine(wave, c.num("wave_period"), sst, if (maxToday.isNaN()) wave else maxToday)
    }

    private fun parseRiver(body: String?): River? {
        if (body.isNullOrEmpty()) return null
        val d = JSONObject(body).optJSONObject("daily") ?: return null
        val times = d.getJSONArray("time")
        val flows = d.getJSONArray("river_discharge")
        val days = (0 until times.length()).mapNotNull { i ->
            val v = flows.optDouble(i, Double.NaN)
            if (v.isNaN()) null else {
                val name = LocalDate.parse(times.getString(i)).dayOfWeek
                    .getDisplayName(TextStyle.SHORT, Locale.getDefault())
                name to v
            }
        }
        if (days.isEmpty()) return null
        val peak = days.maxBy { it.second }
        // Ignore trickles (no real river nearby).
        if (peak.second < 1.0) return null
        return River(days.first().second, peak.second, peak.first, days)
    }
}
