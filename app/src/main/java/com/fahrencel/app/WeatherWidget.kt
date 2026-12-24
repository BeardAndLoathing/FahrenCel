package com.fahrencel.app

import android.annotation.SuppressLint
import android.appwidget.AppWidgetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.content.Context
import android.content.res.Configuration
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider as DayNightColorProvider
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.RowScope
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import kotlin.math.max
import kotlin.math.roundToInt

class WeatherWidget : GlanceAppWidget() {

    // Exact: we get the real size the launcher gives us and pick a layout to fit it.
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        // Real widgets have positive IDs; the app's live preview uses a made-up one.
        val appWidgetId = try {
            GlanceAppWidgetManager(context).getAppWidgetId(id)
        } catch (e: Exception) {
            AppWidgetManager.INVALID_APPWIDGET_ID
        }
        provideContent {
            // Changes whenever weather, units, style or looks change (see WidgetUpdater).
            val version = currentState(WidgetUpdater.VERSION) ?: 0L
            val snap = remember(version) { Snapshot.load(context, appWidgetId) }
            CompositionLocalProvider(
                LocalColors provides snap.colors(),
                LocalStyle provides snap.style,
                LocalNote provides snap.note,
            ) {
                WidgetRoot(snap)
            }
        }
    }
}

// ================= What to draw =================

/** Everything one widget needs to draw, read once per update. */
private class Snapshot(
    val data: WeatherData?,
    val alert: Alert?,
    val kelvin: Boolean,
    val style: WidgetStyle,
    /** Looks with "Live sky" / "Temperature" already turned into real colors. */
    val day: WidgetTheme,
    val night: WidgetTheme,
    val isNight: Boolean,
    /** Shows "My location" but the phone's location has never been known. */
    val needsLocation: Boolean,
    val note: Note?,
) {
    val current: WidgetTheme get() = if (isNight) night else day

    /**
     * Plain-color looks switch with the phone's dark mode instantly. Images (gradients,
     * sky, photos) switch at the next refresh instead.
     */
    val liveDayNight: Boolean
        get() = day != night &&
            day.bgMode == BgMode.COLORS && !day.isGradient &&
            night.bgMode == BgMode.COLORS && !night.isGradient

    fun colors(): GColors = when {
        current.bgMode == BgMode.WALLPAPER -> GColors.wallpaper(current.naturalIcons)
        liveDayNight -> GColors.of(day.textColors(), night.textColors())
        else -> current.textColors().let { GColors.of(it, it) }
    }

    companion object {
        fun load(ctx: Context, appWidgetId: Int): Snapshot {
            val preview = if (appWidgetId <= 0) PreviewOverride.current() else null
            val placeId = preview?.placeId ?: WidgetPrefs.placeFor(ctx, appWidgetId)
            val looks = preview?.let { Looks(it.theme, it.theme) } ?: ThemeStore.looks(ctx, appWidgetId)
            val data = WeatherStore.load(ctx, placeId)
            val pro = Pro.isPro(ctx)
            val baseStyle = StyleStore.get(ctx).gated(pro)
            // A widget's own unit order (Pro) wins over the app setting.
            val ownEmphasis = when {
                preview != null -> preview.emphasis
                pro && appWidgetId > 0 -> WidgetPrefs.emphasisFor(ctx, appWidgetId)
                else -> null
            }
            val style = ownEmphasis?.let { baseStyle.copy(emphasis = it) } ?: baseStyle
            val nowSec = System.currentTimeMillis() / 1000
            val night = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            return Snapshot(
                data = data,
                alert = data?.let { Alerts.compute(it, style.emphasis.cFirst) },
                kelvin = AppPrefs.kelvin(ctx),
                style = style,
                day = ThemeRender.effective(looks.day, data, nowSec),
                night = ThemeRender.effective(looks.night, data, nowSec),
                isNight = night,
                needsLocation = placeId == Places.HERE && WeatherStore.loadLocation(ctx) == null,
                note = if (preview != null) null else {
                    Note.of(
                        RefreshStatus.get(ctx), RefreshStatus.startedAt(ctx), data?.updatedAtMillis, System.currentTimeMillis(),
                        moved = placeId == Places.HERE && WeatherStore.locationOutdated(ctx),
                    )
                },
            )
        }
    }
}

/** Something to say about how fresh the weather is. It takes the place name's or condition's spot. */
data class Note(val text: String, val warn: Boolean, /** For 1-wide widgets. */ val short: String = text) {
    companion object {
        /** [updatedAt] is null when there is no weather yet. [moved]: the phone has probably left this place. */
        fun of(state: RefreshState, startedAt: Long, updatedAt: Long?, now: Long, moved: Boolean = false): Note? {
            val hours = updatedAt?.let { (now - it) / 3_600_000L } ?: 0
            return when {
                state == RefreshState.UPDATING -> Note("Updating…", warn = false)
                state == RefreshState.OFFLINE && hours >= 3 -> {
                    val age = if (hours >= 48) "${hours / 24}d" else "${hours}h"
                    Note("Offline, $age old", warn = true, short = "Offline $age")
                }
                state == RefreshState.OFFLINE -> Note("No internet", warn = true)
                moved -> Note("Moved? Open app", warn = true, short = "Open app")
                // Another place may have failed; only say so if this one is still old.
                state == RefreshState.FAILED && (updatedAt == null || updatedAt < startedAt) -> Note("Not updated", warn = true)
                hours >= 48 -> Note("${hours / 24} days old", warn = true)
                hours >= 3 -> Note("$hours hours old", warn = true)
                else -> null
            }
        }
    }
}

/** A color that can differ between light and dark mode. */
private fun dn(day: Color, night: Color): ColorProvider =
    if (day == night) ColorProvider(day) else DayNightColorProvider(day = day, night = night)

/** A color resource, so the launcher itself follows wallpaper and dark-mode changes. Glance has no public way to say this. */
@SuppressLint("RestrictedApi")
private fun fromResource(@ColorRes id: Int): ColorProvider = ColorProvider(id)

/** Widget colors, ready for light and dark mode. */
private class GColors(
    val text: ColorProvider,
    val dim: ColorProvider,
    val info: ColorProvider,
    val warn: ColorProvider,
    val danger: ColorProvider,
    val infoBg: ColorProvider,
    val warnBg: ColorProvider,
    val dangerBg: ColorProvider,
    /** Soft see-through panel behind forecast rows. */
    val panel: ColorProvider,
    private val iconFn: (Long) -> ColorProvider,
    private val dayColors: ThemeColors,
    private val nightColors: ThemeColors,
) {
    fun icon(tint: Long): ColorProvider = iconFn(tint)

    /** Temperature-colored text (icy blue to hot red). */
    fun temp(tempC: Double): ColorProvider =
        dn(TempScale.forText(tempC, dayColors), TempScale.forText(tempC, nightColors))

    companion object {
        fun of(day: ThemeColors, night: ThemeColors) = GColors(
            text = dn(day.text, night.text),
            dim = dn(day.dim, night.dim),
            info = dn(day.info, night.info),
            warn = dn(day.warn, night.warn),
            danger = dn(day.danger, night.danger),
            infoBg = dn(day.infoBg, night.infoBg),
            warnBg = dn(day.warnBg, night.warnBg),
            dangerBg = dn(day.dangerBg, night.dangerBg),
            panel = dn(day.text.copy(alpha = 0.08f), night.text.copy(alpha = 0.08f)),
            iconFn = { t -> dn(day.icon(t), night.icon(t)) },
            dayColors = day,
            nightColors = night,
        )

        /** "Match my wallpaper": text colors come from the phone's own color palette. */
        fun wallpaper(natural: Boolean): GColors {
            val light = ThemeColors(Color.Black, Color.Black, darkText = true, naturalIcons = natural)
            val dark = ThemeColors(Color.White, Color.White, darkText = false, naturalIcons = natural)
            val text = fromResource(R.color.dw_wall_text)
            return GColors(
                text = text,
                dim = fromResource(R.color.dw_wall_dim),
                info = dn(light.info, dark.info),
                warn = dn(light.warn, dark.warn),
                danger = dn(light.danger, dark.danger),
                infoBg = dn(light.info.copy(alpha = 0.18f), dark.info.copy(alpha = 0.18f)),
                warnBg = dn(light.warn.copy(alpha = 0.18f), dark.warn.copy(alpha = 0.18f)),
                dangerBg = dn(light.danger.copy(alpha = 0.18f), dark.danger.copy(alpha = 0.18f)),
                panel = dn(Color.Black.copy(alpha = 0.06f), Color.White.copy(alpha = 0.08f)),
                iconFn = { t -> if (natural) dn(light.icon(t), dark.icon(t)) else text },
                dayColors = light,
                nightColors = dark,
            )
        }
    }
}

private val LocalColors = staticCompositionLocalOf {
    Themes.MIDNIGHT.textColors().let { GColors.of(it, it) }
}
private val LocalNote = staticCompositionLocalOf<Note?> { null }
private val LocalStyle = staticCompositionLocalOf { WidgetStyle() }

/** Text color and background tint for a warning line. */
@Composable
private fun alertColors(level: AlertLevel): Pair<ColorProvider, ColorProvider> {
    val c = LocalColors.current
    return when (level) {
        AlertLevel.INFO -> c.info to c.infoBg
        AlertLevel.WARN -> c.warn to c.warnBg
        AlertLevel.DANGER -> c.danger to c.dangerBg
    }
}

private fun solid(t: WidgetTheme): Color = Color(t.colors[0]).copy(alpha = t.opacity)

// ================= Small building blocks =================

/** Anything smaller is too hard to read on a home screen. */
private const val MIN_TEXT = 10

@Composable
private fun T(
    text: String,
    size: Int,
    bold: Boolean = false,
    color: ColorProvider = LocalColors.current.text,
    modifier: GlanceModifier = GlanceModifier,
    align: TextAlign = TextAlign.Start,
) {
    Text(
        text = text,
        modifier = modifier,
        style = TextStyle(
            color = color,
            fontSize = size.coerceAtLeast(MIN_TEXT).sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            textAlign = align,
            fontFamily = FontFamily(LocalStyle.current.font.family),
        ),
        maxLines = 1,
    )
}

/** A temperature number: bold and/or temperature-colored, per the style settings. */
@Composable
private fun TempT(text: String, tempC: Double, size: Int, secondary: Boolean = false) {
    val st = LocalStyle.current
    val c = LocalColors.current
    T(
        text, size,
        bold = st.boldNumbers && !secondary,
        color = when {
            st.tempColors -> c.temp(tempC)
            secondary -> c.dim
            else -> c.text
        },
    )
}

@Composable
private fun Icon(@DrawableRes res: Int, description: String?, size: Dp, color: ColorProvider) {
    Image(
        provider = ImageProvider(res),
        contentDescription = description,
        modifier = GlanceModifier.size(size),
        colorFilter = ColorFilter.tint(color),
    )
}

@Composable
private fun ConditionIcon(c: Condition, size: Dp) =
    Icon(c.iconFor(LocalStyle.current.filledIcons), c.label, size, LocalColors.current.icon(c.tint))

/**
 * The current temperature. "First" draws both units alike; "Big" draws the other one smaller, in the weather's color.
 * [stacked] puts the second unit under the first; otherwise it sits beside it.
 */
@Composable
private fun HeroTemps(d: WeatherData, kelvin: Boolean, bigSize: Int, small: Int, stacked: Boolean, center: Boolean = false) {
    val st = LocalStyle.current
    val c = LocalColors.current
    val (first, second) = Units.pair(d.tempC, st.emphasis.cFirst)
    val equal = !st.emphasis.firstBigger
    // On small widgets, two equal numbers only fit if they don't also grow with the phone's text size.
    val fontScale = LocalContext.current.resources.configuration.fontScale.coerceAtLeast(1f)
    val fit = if (LocalSize.current.width.value < 200f) 0.85f / fontScale else 0.9f
    val big = if (equal) (bigSize * fit).toInt() else bigSize
    val secondSize = if (equal) big else small
    val firstColor = if (st.tempColors) c.temp(d.tempC) else c.text
    val secondColor = if (equal) firstColor else if (st.tempColors) c.temp(d.tempC) else c.icon(d.condition.tint)
    val kSize = (secondSize * 0.8f).toInt().coerceAtLeast(10)
    if (stacked) {
        Column(horizontalAlignment = if (center) Alignment.CenterHorizontally else Alignment.Start) {
            T(first, big, bold = st.boldNumbers, color = firstColor)
            T(second, secondSize, bold = equal && st.boldNumbers, color = secondColor)
            if (kelvin) T(Units.k(d.tempC), kSize, color = c.dim)
        }
    } else {
        Row(verticalAlignment = Alignment.Bottom) {
            T(first, big, bold = st.boldNumbers, color = firstColor)
            Spacer(GlanceModifier.width(6.dp))
            T(second, secondSize, bold = equal && st.boldNumbers, color = secondColor)
            if (kelvin) {
                Spacer(GlanceModifier.width(6.dp))
                T(Units.k(d.tempC), kSize, color = c.dim)
            }
        }
    }
}

@Composable
private fun NoteText(n: Note, size: Int, modifier: GlanceModifier = GlanceModifier, align: TextAlign = TextAlign.Start) =
    T(if (LocalSize.current.width.value < 100f) n.short else n.text, size, bold = true, color = if (n.warn) LocalColors.current.warn else LocalColors.current.dim, modifier = modifier, align = align)

/** Shows that a tap refreshes. The whole widget reacts to the tap, so this can stay small. */
@Composable
private fun RefreshIcon() = Icon(R.drawable.ic_refresh, "Refresh weather", 14.dp, LocalColors.current.dim)

/** The place name with a pin, if the style shows it; a [Note] replaces it when there is one. */
@Composable
private fun CityLine(d: WeatherData, size: Int, center: Boolean = false) {
    LocalNote.current?.let {
        NoteText(it, size, if (center) GlanceModifier.fillMaxWidth() else GlanceModifier, if (center) TextAlign.Center else TextAlign.Start)
        return
    }
    if (!LocalStyle.current.showPlace) return
    val name = d.city ?: d.area ?: return
    Row(
        modifier = if (center) GlanceModifier.fillMaxWidth() else GlanceModifier,
        horizontalAlignment = if (center) Alignment.CenterHorizontally else Alignment.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(R.drawable.ic_location_on, null, (size + 1).dp, LocalColors.current.dim)
        Spacer(GlanceModifier.width(2.dp))
        T(name, size, bold = true, color = LocalColors.current.dim)
    }
}

/** A thin line between sections. */
@Composable
private fun Divider(top: Dp = 0.dp, bottom: Dp = 0.dp) {
    Spacer(GlanceModifier.height(top))
    Box(GlanceModifier.fillMaxWidth().height(1.dp).background(LocalColors.current.panel)) {}
    Spacer(GlanceModifier.height(bottom))
}

/** The widget's height in dp, less when the phone's text size is turned up, since text then needs more room. */
@Composable
private fun scaledHeight(): Float =
    LocalSize.current.height.value / LocalContext.current.resources.configuration.fontScale.coerceAtLeast(1f)

/** "66°F" -> "66°", for narrow spots that say the unit once. */
private fun String.noUnit(): String = removeSuffix("F").removeSuffix("C")

/** Whether Celsius leads, per the style settings. */
@Composable
private fun cf(): Boolean = LocalStyle.current.emphasis.cFirst

// ================= Root: choose a layout from the widget's real size =================

@Composable
private fun WidgetRoot(snap: Snapshot) {
    val ctx = LocalContext.current
    val data = snap.data
    val alert = snap.alert
    val kelvin = snap.kelvin
    val theme = snap.current
    val size = LocalSize.current
    val wDp = size.width.value
    val hDp = size.height.value
    val cols = WidgetGrid.cols(wDp)
    val rows = WidgetGrid.rows(hDp)
    val pad = if (cols == 1 || rows == 1) 8.dp else 12.dp

    // Tall, narrow widgets glow from the top middle; the rest from the top left.
    val narrow = cols == 1 && rows > 1
    // One picture for everything behind the text. Android limits how much image data a widget may use.
    val picture = ThemeRender.widgetBitmap(ctx, theme, wDp, hDp, glow = data?.let { d ->
        { canvas, w, h ->
            drawGlow(canvas, d.condition.tint, w, h, if (narrow) 0.5f else 0.18f, if (narrow) 0.36f / rows else 0.12f)
        }
    })
    val background = when {
        theme.bgMode == BgMode.WALLPAPER -> GlanceModifier.background(fromResource(R.color.dw_wall_bg))
        snap.liveDayNight -> GlanceModifier.background(dn(solid(snap.day), solid(snap.night)))
        theme.needsBaseBitmap -> GlanceModifier.background(
            ImageProvider(picture!!),
            ContentScale.FillBounds,
        )
        else -> GlanceModifier.background(ColorProvider(solid(theme)))
    }

    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .then(background)
            .cornerRadius(theme.corner.dp)
            .clickable(actionRunCallback<RefreshAction>()),
    ) {
        if (picture != null && !theme.needsBaseBitmap) {
            Image(
                provider = ImageProvider(picture),
                contentDescription = null,
                modifier = GlanceModifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds,
            )
        }
        Box(
            modifier = GlanceModifier.fillMaxSize().padding(pad),
            contentAlignment = Alignment.Center,
        ) {
            if (data == null) {
                T(
                    if (snap.needsLocation) "Open FahrenCel to set a place" else snap.note?.text ?: "Tap to load weather",
                    12,
                    align = TextAlign.Center,
                )
            } else {
                when {
                    cols == 1 && rows == 1 -> Tiny(data, kelvin)
                    cols == 1 -> Tower(data, kelvin, rows)
                    rows == 1 && cols == 2 -> Strip2(data, kelvin)
                    rows == 1 && cols == 3 -> Strip3(data, kelvin)
                    rows == 1 -> Strip4(data, kelvin)
                    cols == 2 && rows >= 3 -> Square3(data, kelvin)
                    cols == 2 -> Square2(data, kelvin)
                    rows == 2 -> Medium(data, alert, kelvin, cols)
                    else -> Large(data, alert, kelvin, cols)
                }
            }
        }
    }
}

// ---- 1x1 ----

@Composable
private fun Tiny(d: WeatherData, kelvin: Boolean) {
    Column(modifier = GlanceModifier.fillMaxSize()) {
        // No room for both, so a note takes the icon's place. With large text, both temperatures come first.
        val note = LocalNote.current
        val short = scaledHeight() < 80f
        if (note != null) NoteText(note, 10) else if (!short) ConditionIcon(d.condition, 18.dp)
        Spacer(GlanceModifier.defaultWeight())
        HeroTemps(d, kelvin, if (kelvin) 18 else if (short && note != null) 17 else 21, 12, stacked = true)
        if (!kelvin && LocalNote.current == null && scaledHeight() >= 98f) CityLine(d, 10)
    }
}

// ---- 1x2, 1x3, 1x4 ----

@Composable
private fun Tower(d: WeatherData, kelvin: Boolean, rows: Int) {
    val st = LocalStyle.current
    // Room for forecast rows under the current weather (about 175 dp).
    val days = rows >= 4 && st.showDaily
    val room = (scaledHeight() - 175f) / (if (days && st.showHourly) 2 else 1)
    // Glance shows at most 10 items in one column, so each part gets a column of its own.
    Column(modifier = GlanceModifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(GlanceModifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            CityLine(d, 10, center = true)
            Spacer(GlanceModifier.height(6.dp))
            ConditionIcon(d.condition, 30.dp)
            Spacer(GlanceModifier.height(4.dp))
            HeroTemps(d, kelvin, if (kelvin) 18 else 22, 12, stacked = true, center = true)
        }
        Spacer(GlanceModifier.defaultWeight())
        Column(GlanceModifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { HiLoLines(d) }
        if (rows > 2) {
            Spacer(GlanceModifier.defaultWeight())
            if (st.showHourly) HourRows(d, (room / 32f).toInt().coerceIn(1, 6))
            if (days) DayRows(d, (room / 48f).toInt().coerceIn(1, 6))
        }
    }
}

@Composable
private fun HiLoLines(d: WeatherData) {
    if (!LocalStyle.current.showHiLo) return
    val (a, b) = Units.hiLoPair(d.today.hiC, d.today.loC, cf())
    T(a, 10, align = TextAlign.Center)
    T(b, 9, color = LocalColors.current.dim, align = TextAlign.Center)
}

/** Next hour, then every 3 hours (same as the hourly strip). */
private fun nextHours(d: WeatherData, n: Int): List<Hour> =
    d.hours.drop(1).filterIndexed { i, _ -> i % 3 == 0 }.take(n)

/** Time and icon on the left, both temperatures on the right. */
@Composable
private fun HourRows(d: WeatherData, n: Int) {
    Column(GlanceModifier.fillMaxWidth()) {
        Divider(bottom = 4.dp)
        nextHours(d, n).forEach { h ->
            val (a, b) = Units.pair(h.tempC, cf())
            Row(GlanceModifier.fillMaxWidth().padding(bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Column {
                    T(d.clock(h.time), 10, color = LocalColors.current.dim)
                    ConditionIcon(Condition.fromCode(h.code, h.isDay), 14.dp)
                }
                Spacer(GlanceModifier.defaultWeight())
                Column(horizontalAlignment = Alignment.End) {
                    TempT(a, h.tempC, 11)
                    TempT(b, h.tempC, 10, secondary = true)
                }
            }
        }
    }
}

/** Day and icon, then high/low in both units underneath. */
@Composable
private fun DayRows(d: WeatherData, n: Int) {
    Column(GlanceModifier.fillMaxWidth()) {
        Divider(bottom = 4.dp)
        d.days.take(n).forEach { day ->
            val (a, b) = Units.hiLoPair(day.hiC, day.loC, cf())
            Column(GlanceModifier.fillMaxWidth().padding(bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T(d.dayName(day.time), 10, bold = true)
                    Spacer(GlanceModifier.width(4.dp))
                    ConditionIcon(Condition.fromCode(day.code, isDay = true), 14.dp)
                }
                TempT(a, day.hiC, 11)
                TempT(b, day.hiC, 10, secondary = true)
            }
        }
    }
}

// ---- 2x1 ----

@Composable
private fun Strip2(d: WeatherData, kelvin: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        ConditionIcon(d.condition, 28.dp)
        Spacer(GlanceModifier.width(8.dp))
        Column {
            // Small enough that "102°F 39°C" fits; both units always have to show.
            HeroTemps(d, kelvin, if (kelvin) 16 else 21, 14, stacked = false)
            T(d.condition.label, 11, color = LocalColors.current.dim)
            CityLine(d, 10)
        }
    }
}

// ---- 3x1 ----

@Composable
private fun Strip3(d: WeatherData, kelvin: Boolean) {
    val st = LocalStyle.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        ConditionIcon(d.condition, 36.dp)
        Spacer(GlanceModifier.width(10.dp))
        Column {
            HeroTemps(d, kelvin, if (kelvin) 22 else 28, 15, stacked = false)
            val short = scaledHeight() < 80f // room for only one more line
            if (st.showHiLo && !(short && LocalNote.current != null)) {
                T("H ${Units.both(d.today.hiC, cf())}   L ${Units.both(d.today.loC, cf())}", 11, color = LocalColors.current.dim)
            }
            LocalNote.current?.let { NoteText(it, 11) } ?: if (short && st.showHiLo) Unit else T(
                listOfNotNull(d.condition.label, if (st.showPlace) d.city else null).joinToString(" · "),
                11, color = LocalColors.current.dim,
            )
        }
    }
}

// ---- 4x1 ----

@Composable
private fun Strip4(d: WeatherData, kelvin: Boolean) {
    val st = LocalStyle.current
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        ConditionIcon(d.condition, 40.dp)
        Spacer(GlanceModifier.width(10.dp))
        Column(modifier = GlanceModifier.defaultWeight()) {
            HeroTemps(d, kelvin, if (kelvin) 22 else 28, 16, stacked = false)
            if (st.showFeels && !(st.showHiLo && scaledHeight() < 80f)) T("Feels ${Units.both(d.feelsC, cf())}", 11, color = LocalColors.current.dim)
            if (st.showHiLo) {
                T("H ${Units.both(d.today.hiC, cf())}   L ${Units.both(d.today.loC, cf())}", 11, color = LocalColors.current.dim)
            }
        }
        Spacer(GlanceModifier.width(6.dp))
        Column(horizontalAlignment = Alignment.End) {
            if (st.showPlace) d.city?.let { T(it, 12, bold = true, align = TextAlign.End) }
            LocalNote.current?.let { NoteText(it, 11, align = TextAlign.End) }
                ?: T(d.condition.label, 11, color = LocalColors.current.dim, align = TextAlign.End)
            RefreshIcon()
        }
    }
}

// ---- 2x2 and 2x3 ----

@Composable
private fun SquareTop(d: WeatherData, kelvin: Boolean) {
    val short = scaledHeight() < 205f
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(GlanceModifier.defaultWeight()) { CityLine(d, 11) }
        RefreshIcon()
    }
    Spacer(GlanceModifier.height(6.dp))
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = GlanceModifier.defaultWeight()) {
            HeroTemps(d, kelvin, if (kelvin) (if (short) 22 else 28) else if (short) 28 else 34, 16, stacked = true)
        }
        ConditionIcon(d.condition, 46.dp)
    }
    if (short) return // the icon already says it
    Spacer(GlanceModifier.height(3.dp))
    T(d.condition.label, 11, color = LocalColors.current.dim)
}

@Composable
private fun Square2(d: WeatherData, kelvin: Boolean) {
    Column(modifier = GlanceModifier.fillMaxSize()) {
        SquareTop(d, kelvin)
        Spacer(GlanceModifier.defaultWeight())
        StatPanel(d)
    }
}

@Composable
private fun Square3(d: WeatherData, kelvin: Boolean) {
    val st = LocalStyle.current
    Column(modifier = GlanceModifier.fillMaxSize()) {
        SquareTop(d, kelvin)
        Spacer(GlanceModifier.height(8.dp))
        StatPanel(d)
        Spacer(GlanceModifier.defaultWeight())
        when {
            st.showHourly -> HourlyStrip(d, 4)
            st.showDaily -> DailyStrip(d)
        }
    }
}

/** High/low, feels-like and chance of rain, side by side. */
@Composable
private fun StatPanel(d: WeatherData) {
    val st = LocalStyle.current
    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(LocalColors.current.panel)
            .cornerRadius(14.dp)
            .padding(vertical = 5.dp),
    ) {
        if (st.showHiLo) {
            val (a, b) = Units.hiLoPair(d.today.hiC, d.today.loC, cf())
            Stat("H / L", a.noUnit(), b)
        }
        if (st.showFeels) {
            val (a, b) = Units.pair(d.feelsC, cf())
            Stat("Feels", a, b)
        }
        Stat("Rain", "${d.today.precipProb}%", "chance")
    }
}

@Composable
private fun RowScope.Stat(label: String, value: String, sub: String) {
    Column(modifier = GlanceModifier.defaultWeight(), horizontalAlignment = Alignment.CenterHorizontally) {
        T(label.uppercase(), 9, color = LocalColors.current.dim)
        T(value, 11, bold = true)
        T(sub, 9, color = LocalColors.current.dim)
    }
}

// ---- 3x2 and 4x2 ----

@Composable
private fun Medium(d: WeatherData, alert: Alert?, kelvin: Boolean, cols: Int) {
    val st = LocalStyle.current
    val showAlert = st.showAlert && alert != null
    // On short widgets, drop "Feels" first, then the forecast, rather than cutting text off.
    val room = scaledHeight()
    val showDaily = st.showDaily && room >= 172f
    val showFeels = st.showFeels && (!showDaily || room >= 195f)
    // The forecast days always stay; a warning gets its own line only if there's room, else it moves into the header.
    val alertLine = showAlert && (!showDaily || room >= 230f)
    val hasBottom = showAlert || showDaily
    val centered = !hasBottom && !showFeels && !st.showHiLo
    Column(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = if (hasBottom) Alignment.Top else Alignment.CenterVertically,
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Header(d, centered, if (showAlert && !alertLine) alert else null)
        Spacer(GlanceModifier.height(4.dp))
        MainBlock(
            d, kelvin,
            iconSize = 44.dp,
            tempSize = if (cols >= 4) (if (kelvin) 28 else 36) else (if (kelvin) 24 else 32),
            showFeels = showFeels,
        )
        if (hasBottom) {
            Spacer(GlanceModifier.defaultWeight())
            if (alertLine) AlertLine(alert!!)
            if (alertLine && showDaily) Spacer(GlanceModifier.height(6.dp))
            if (showDaily) DailyStrip(d, showDate = room >= 190f)
        }
    }
}

// ---- 3x3, 4x3 and bigger ----

@Composable
private fun Large(d: WeatherData, alert: Alert?, kelvin: Boolean, cols: Int) {
    val st = LocalStyle.current
    val showAlert = st.showAlert && alert != null
    // What the main parts need, in dp. Extras are added only while they fit, so nothing gets cut off.
    val spare = scaledHeight() - 115f - (if (st.showHourly) 77f else 0f) - (if (st.showDaily) (if (cols >= 4) 71f else 84f) else 0f)
    val showFeels = st.showFeels && spare >= 15f
    val alertLine = showAlert && spare >= 50f
    val showUpdated = st.showUpdated && spare >= (if (alertLine) 68f else 33f)
    val hasBottom = st.showHourly || st.showDaily || showUpdated
    val centered = !hasBottom && !showAlert && !showFeels && !st.showHiLo
    Column(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = if (hasBottom) Alignment.Top else Alignment.CenterVertically,
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Header(d, centered, if (showAlert && !alertLine) alert else null)
        Spacer(GlanceModifier.height(6.dp))
        MainBlock(
            d, kelvin,
            iconSize = 52.dp,
            tempSize = if (cols >= 4) (if (kelvin) 30 else 40) else (if (kelvin) 26 else 34),
            showFeels = showFeels,
        )
        if (alertLine) {
            Spacer(GlanceModifier.height(8.dp))
            AlertLine(alert!!)
        }
        if (hasBottom) {
            Spacer(GlanceModifier.defaultWeight())
            if (st.showHourly) HourlyStrip(d, if (cols >= 4) 5 else 4)
            if (st.showHourly && st.showDaily) Spacer(GlanceModifier.height(8.dp))
            if (st.showDaily) DailyStrip(d)
            if (showUpdated) {
                T(
                    "Updated ${d.updatedClock()}", 10, color = LocalColors.current.dim,
                    modifier = GlanceModifier.fillMaxWidth().padding(top = 4.dp), align = TextAlign.Center,
                )
            }
        }
    }
}

// ---- Shared pieces for the bigger layouts ----

@Composable
private fun Header(d: WeatherData, centered: Boolean, alert: Alert? = null) {
    val st = LocalStyle.current
    if (centered) {
        LocalNote.current?.let { NoteText(it, 11) }
            ?: if (st.showPlace) T(d.placeLabel ?: "Locating…", 11, bold = true, color = LocalColors.current.dim) else Unit
        return
    }
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        // A warning needs the room more than the place name does.
        val alertAlone = alert != null && LocalNote.current == null &&
            (LocalSize.current.width.value < 300f || alert.text.length > 40)
        if (alertAlone) {
            Unit
        } else if (st.showPlace) {
            Icon(R.drawable.ic_location_on, null, 12.dp, LocalColors.current.dim)
            Spacer(GlanceModifier.width(3.dp))
            T(
                (if (alert != null) d.city else null) ?: d.placeLabel ?: "Locating…", 11, bold = true, color = LocalColors.current.dim,
                modifier = GlanceModifier.defaultWeight(),
            )
        } else {
            Spacer(GlanceModifier.defaultWeight())
        }
        val note = LocalNote.current
        if (note != null) {
            NoteText(note, 11, align = TextAlign.End)
        } else if (alert != null) {
            val (fg, _) = alertColors(alert.level)
            Icon(alert.icon, null, 12.dp, fg)
            Spacer(GlanceModifier.width(3.dp))
            T(
                alert.text, 11, color = fg, align = if (alertAlone) TextAlign.Start else TextAlign.End,
                modifier = if (alertAlone) GlanceModifier.defaultWeight() else GlanceModifier,
            )
        } else {
            T(d.condition.label, 11, color = LocalColors.current.dim, align = TextAlign.End)
        }
        Spacer(GlanceModifier.width(6.dp))
        RefreshIcon()
    }
}

@Composable
private fun MainBlock(d: WeatherData, kelvin: Boolean, iconSize: Dp, tempSize: Int, showFeels: Boolean = LocalStyle.current.showFeels) {
    val st = LocalStyle.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        ConditionIcon(d.condition, iconSize)
        Spacer(GlanceModifier.width(12.dp))
        Column {
            HeroTemps(d, kelvin, tempSize, (tempSize * 0.47f).toInt().coerceAtLeast(13), stacked = false)
            if (showFeels) T("Feels ${Units.both(d.feelsC, cf())}", 11, color = LocalColors.current.dim)
            if (st.showHiLo) {
                T("H ${Units.both(d.today.hiC, cf())}   L ${Units.both(d.today.loC, cf())}", 11, color = LocalColors.current.dim)
            }
        }
    }
}

@Composable
private fun AlertLine(a: Alert) {
    val (fg, bg) = alertColors(a.level)
    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(bg)
            .cornerRadius(10.dp)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(a.icon, null, 14.dp, fg)
        Spacer(GlanceModifier.width(6.dp))
        T(a.text, 11, color = fg)
    }
}

@Composable
private fun HourlyStrip(d: WeatherData, count: Int) {
    // Next hour, then every 3 hours.
    val points = d.hours.drop(1).filterIndexed { i, _ -> i % 3 == 0 }.take(count)
    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(LocalColors.current.panel)
            .cornerRadius(14.dp)
            .padding(vertical = 4.dp),
    ) {
        points.forEach { h ->
            Column(
                modifier = GlanceModifier.defaultWeight(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                T(d.clock(h.time), 10, color = LocalColors.current.dim)
                ConditionIcon(Condition.fromCode(h.code, h.isDay), 20.dp)
                val (a, b) = Units.pair(h.tempC, cf())
                TempT(a, h.tempC, 11)
                TempT(b, h.tempC, 10, secondary = true)
            }
        }
    }
}

@Composable
private fun DailyStrip(d: WeatherData, showDate: Boolean = true) {
    // As many days as fit (about 54 dp each), 3 to 6.
    val usable = LocalSize.current.width.value - 24f
    val days = d.days.take((usable / 54f).toInt().coerceIn(3, 6))
    // "Wed 11/25" on one line where columns are wide enough; otherwise the date goes underneath.
    val oneLine = usable / days.size.coerceAtLeast(1) >= 60f
    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(LocalColors.current.panel)
            .cornerRadius(14.dp)
            .padding(vertical = 4.dp),
    ) {
        days.forEach { day ->
            Column(
                modifier = GlanceModifier.defaultWeight(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (oneLine) {
                    T("${d.dayName(day.time)} ${d.shortDate(day.time)}", 10, bold = true)
                } else {
                    T(d.dayName(day.time), 11, bold = true)
                    if (showDate) T(d.shortDate(day.time), 9, color = LocalColors.current.dim)
                }
                ConditionIcon(Condition.fromCode(day.code, isDay = true), 20.dp)
                val (a, b) = Units.hiLoPair(day.hiC, day.loC, cf())
                TempT(a, day.hiC, 11)
                TempT(b, day.hiC, 10, secondary = true)
            }
        }
    }
}

// ================= Actions =================

/** Tapping the widget refreshes the weather, showing "Updating…" meanwhile. */
class RefreshAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        WeatherScheduler.refreshNow(context, allPlaces = false)
    }
}

/** A soft light in the weather's color behind the content, fading out from one corner. */
private fun drawGlow(canvas: Canvas, tint: Long, w: Float, h: Float, cx: Float, cy: Float) {
    val rgb = (tint and 0xFFFFFF).toInt()
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            w * cx, h * cy, max(w, h) * 0.9f,
            intArrayOf(rgb or (0x38 shl 24), rgb), floatArrayOf(0f, 0.7f), Shader.TileMode.CLAMP,
        )
    }
    canvas.drawRect(0f, 0f, w, h, paint)
}
