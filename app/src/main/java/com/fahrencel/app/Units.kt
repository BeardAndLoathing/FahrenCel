package com.fahrencel.app

import java.util.Locale

object Units {
    /** Weather arrives in Celsius; Fahrenheit is worked out here, before any rounding. */
    fun cToF(c: Double): Double = c * 9.0 / 5.0 + 32.0

    fun f(c: Double) = "${r(cToF(c))}°F"
    fun c(c: Double) = "${r(c)}°C"
    fun k(c: Double) = "${r(c + 273.15)} K"

    /** "49°F · 10°C", or "10°C · 49°F" when Celsius comes first. */
    fun both(t: Double, cFirst: Boolean = false) =
        if (cFirst) "${c(t)} · ${f(t)}" else "${f(t)} · ${c(t)}"

    /** °F and °C always (in the chosen order), plus K if the user turned it on. */
    fun line(t: Double, kelvin: Boolean, sep: String = "  ", cFirst: Boolean = false): String {
        val units = if (cFirst) listOf(c(t), f(t)) else listOf(f(t), c(t))
        return (if (kelvin) units + k(t) else units).joinToString(sep)
    }

    /** The leading and the second temperature, e.g. ("49°F", "10°C"). */
    fun pair(t: Double, cFirst: Boolean): Pair<String, String> =
        if (cFirst) c(t) to f(t) else f(t) to c(t)

    /** High/low pair for a day, in the chosen order. */
    fun hiLoPair(hi: Double, lo: Double, cFirst: Boolean): Pair<String, String> =
        if (cFirst) hiLoC(hi, lo) to hiLoF(hi, lo) else hiLoF(hi, lo) to hiLoC(hi, lo)

    fun hiLoF(hi: Double, lo: Double) = "${r(cToF(hi))}/${r(cToF(lo))}°F"
    fun hiLoC(hi: Double, lo: Double) = "${r(hi)}/${r(lo)}°C"

    /** Wind speed in the one unit the user picked. Unlike temperature, only one is shown. */
    fun wind(kmh: Double, inKmh: Boolean): String =
        if (inKmh) "${r(kmh)} km/h" else "${r(kmh * 0.621371)} mph"

    /** Meters and feet, metric first when °C comes first. */
    fun length(m: Double, metricFirst: Boolean, decimals: Boolean = false): String {
        val meters = if (decimals) String.format(Locale.getDefault(), "%.1f m", m) else "${r(m)} m"
        val feet = "${r(m * 3.28084)} ft"
        return if (metricFirst) "$meters · $feet" else "$feet · $meters"
    }

    /** River flow in cubic meters and cubic feet per second. */
    fun flow(m3s: Double, metricFirst: Boolean): String {
        val metric = "${r(m3s)} m³/s"
        val imperial = "${r(m3s * 35.3147)} ft³/s"
        return if (metricFirst) "$metric · $imperial" else "$imperial · $metric"
    }

    private fun r(v: Double): String = if (v.isNaN()) "–" else Math.round(v).toString()
}
