package com.fahrencel.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

// ================= Settings =================

@Composable
fun SettingsTab(
    kelvin: Boolean,
    isPro: Boolean,
    onKelvin: (Boolean) -> Unit,
    onPro: (Boolean) -> Unit,
    onRefresh: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var style by remember { mutableStateOf(StyleStore.get(ctx)) }
    var clock by remember { mutableStateOf(AppPrefs.clock(ctx)) }
    var windInKmh by remember { mutableStateOf(AppPrefs.windInKmh(ctx)) }
    val version by WeatherStore.version.collectAsStateWithLifecycle()
    val refresh = remember(version) { RefreshStatus.get(ctx) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SectionTitle("Units")
        Text("°F and °C are always shown together.", style = MaterialTheme.typography.bodyMedium)
        Text("Which comes first", style = MaterialTheme.typography.labelLarge)
        UnitOrderChips(style.emphasis) { e ->
            style = StyleStore.get(ctx).copy(emphasis = e) // the widget editor may have changed the rest
            StyleStore.set(ctx, style)
            scope.launch { WidgetUpdater.refreshAll(ctx) }
        }
        Text(
            "\"First\" puts that unit on top or on the left everywhere. \"Big\" also makes it larger. " +
                "Widgets with their own design keep their own order.",
            style = MaterialTheme.typography.bodySmall,
        )
        // Kelvin: a playful opt-in, with the checkbox right next to the question.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { onKelvin(!kelvin) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = kelvin, onCheckedChange = onKelvin)
            Column {
                Text("Feeling extra nerdy?", style = MaterialTheme.typography.bodyLarge)
                Text("Add Kelvin (K) next to °F and °C", style = MaterialTheme.typography.bodySmall)
            }
        }

        Text("Wind speed", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(false to "mph", true to "km/h").forEach { (kmh, label) ->
                FilterChip(
                    selected = windInKmh == kmh,
                    onClick = {
                        windInKmh = kmh
                        AppPrefs.setWindInKmh(ctx, kmh)
                        scope.launch { WidgetUpdater.refreshAll(ctx) }
                    },
                    label = { Text(label) },
                )
            }
        }

        Text("Clock", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ClockStyle.values().forEach { c ->
                FilterChip(
                    selected = clock == c,
                    onClick = {
                        clock = c
                        AppPrefs.setClock(ctx, c)
                        scope.launch { WidgetUpdater.refreshAll(ctx) }
                    },
                    label = { Text(c.label) },
                )
            }
        }

        SettingsDivider()
        SectionTitle("Location")
        Text(
            if (LocationHelper.hasPermission(ctx)) {
                "\"My location\" follows your phone. It updates whenever you open the app."
            } else {
                "Location permission is off, so \"My location\" uses the last known place."
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedButton(onClick = onRefresh) {
            Icon(painterResource(R.drawable.ic_refresh), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                when (refresh) {
                    RefreshState.UPDATING -> "Updating…"
                    RefreshState.OFFLINE -> "No internet, tap to retry"
                    RefreshState.FAILED -> "Couldn't update, tap to retry"
                    RefreshState.IDLE -> "Refresh now"
                }
            )
        }

        SettingsDivider()
        SectionTitle("Developer")
        SwitchRow(
            "Unlock Pro (testing only)",
            "Remove before publishing. Real purchases come in stage 3.",
            isPro,
            onPro,
        )

        SettingsDivider()
        SectionTitle("About")
        Text(
            "Weather data by Open-Meteo.com (CC BY 4.0). Weather icons from Google's Material Symbols.",
            style = MaterialTheme.typography.bodySmall,
        )
        val links = LocalUriHandler.current
        TextButton(onClick = { links.openUri("https://github.com/BeardAndLoathing/FahrenCel/blob/main/PRIVACY.md") }) {
            Text("Privacy policy")
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** Chips for choosing which unit comes first (and bigger). Shared by Settings and Look. */
@Composable
fun UnitOrderChips(current: Emphasis, onChange: (Emphasis) -> Unit) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Emphasis.values().forEach { e ->
            FilterChip(
                selected = current == e,
                onClick = { onChange(e) },
                label = { Text(e.label) },
            )
        }
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
}
