@file:OptIn(ExperimentalLayoutApi::class)

package com.fahrencel.app

import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

private fun pinWidget(ctx: Context, placeId: String, size: WidgetSize) {
    if (!WidgetPin.request(ctx, placeId, size)) {
        Toast.makeText(
            ctx,
            "Your home screen doesn't allow this. Long-press the home screen, tap Widgets, and add FahrenCel.",
            Toast.LENGTH_LONG,
        ).show()
    }
}

/** Phones whose home screens often can't resize widgets or quietly block "add to home screen". */
private val strictLaunchers = setOf("xiaomi", "redmi", "poco", "huawei", "honor", "oppo", "vivo", "realme")

private fun isStrictLauncher(): Boolean = Build.MANUFACTURER.lowercase() in strictLaunchers

/**
 * Returns a function that opens the "Choose a size" picker for a place. Picking a size asks
 * the home screen to add the widget at that size.
 */
@Composable
fun rememberAddWidget(): (String) -> Unit {
    val ctx = LocalContext.current
    var forPlace by remember { mutableStateOf<String?>(null) }
    forPlace?.let { placeId ->
        SizePickerDialog(
            onPick = { size ->
                forPlace = null
                pinWidget(ctx, placeId, size)
            },
            onDismiss = { forPlace = null },
        )
    }
    return { forPlace = it }
}

@Composable
private fun SizePickerDialog(onPick: (WidgetSize) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text("Choose a size") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    WidgetSize.values().forEach { size ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .width(78.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onPick(size) }
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .padding(vertical = 10.dp),
                        ) {
                            SizeDiagram(size.cols, size.rows)
                            Spacer(Modifier.height(6.dp))
                            Text("${size.cols}x${size.rows}", style = MaterialTheme.typography.titleSmall)
                            Text(
                                size.label,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Text(
                    "If your home screen lets you resize widgets, you can stretch any of these later. " +
                        "If it doesn't, remove the widget and add it again in another size.",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (isStrictLauncher()) {
                    Text(
                        "Nothing appears on your home screen? Open Settings > Apps > FahrenCel > " +
                            "Other permissions and allow \"Home screen shortcuts\", then try again.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        },
    )
}

/** A 4x3 grid of cells with the chosen size filled in. */
@Composable
private fun SizeDiagram(cols: Int, rows: Int) {
    val empty = MaterialTheme.colorScheme.outlineVariant
    val full = MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(width = 52.dp, height = 39.dp)) {
        val gap = 2.dp.toPx()
        val cw = (size.width - gap * 3) / 4
        val ch = (size.height - gap * 2) / 3
        for (c in 0 until 4) for (r in 0 until 3) {
            val on = c < cols && r < rows
            drawRoundRect(
                color = if (on) full else empty.copy(alpha = 0.5f),
                topLeft = Offset(c * (cw + gap), r * (ch + gap)),
                size = Size(cw, ch),
                cornerRadius = CornerRadius(3.dp.toPx()),
            )
        }
    }
}

// ================= Widgets =================

@Composable
fun WidgetsTab(isPro: Boolean) {
    val ctx = LocalContext.current
    val version by WeatherStore.version.collectAsStateWithLifecycle()
    var resumeTick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumeTick++
        onPauseOrDispose { }
    }
    val addWidget = rememberAddWidget()
    val ids = remember(resumeTick, version) { PlacedWidgets.ids(ctx) }
    val sharedLook = remember(resumeTick) { ThemeStore.looks(ctx, 0).day }
    val style = remember(resumeTick) { StyleStore.get(ctx) }

    // Grow the sample widget from 1x1 to 4x3, over and over.
    val steps = listOf(1 to 1, 2 to 1, 2 to 2, 4 to 2, 4 to 3)
    var step by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        // Only while the app is on screen.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(1_800)
                step = (step + 1) % steps.size
            }
        }
    }
    val (cols, rows) = steps[step]

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionTitle("Your widgets")
        if (ids.isEmpty()) {
            Card(Modifier.fillMaxWidth(), shape = CardShape, colors = cardColors()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Add your first widget", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "It'll show up here, and you can change its place, colors and layout any time.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        ids.forEach { id ->
            val (c, r) = PlacedWidgets.cells(ctx, id)
            val place = Places.byId(ctx, WidgetPrefs.placeFor(ctx, id))
            val ownLook = if (isPro) ThemeStore.forWidget(ctx, id) else null
            val look = ownLook ?: sharedLook
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CardShape)
                    .clickable { openWidgetEditor(ctx, id) },
                shape = CardShape,
                colors = cardColors(),
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    ThemeThumb(look, selected = false, locked = false)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${place?.name ?: "My location"} · ${c}x$r",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            if (ownLook != null) "Its own look: ${ownLook.name}" else "Shared look: ${look.name}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Text(
                        "Edit",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
            }
        }
        Button(onClick = { addWidget(Places.HERE) }, modifier = Modifier.fillMaxWidth()) {
            Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Add a widget")
        }
        Text(
            "Pick a size, and the widget lands on your home screen. Then its editor opens so you " +
                "can choose the place and look.",
            style = MaterialTheme.typography.bodySmall,
        )

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        SectionTitle("One widget, any size")
        Text(
            "Stretch a widget and it rearranges itself to fit, from a tiny 1x1 up to a big 4x3.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Wallpaper(Modifier.fillMaxWidth()) {
            Box(Modifier.size((WidgetGrid.CELL_W * 4).dp, (WidgetGrid.CELL_H * 3).dp)) {
                CellGrid(Modifier.fillMaxSize())
                LiveWidgetPreview(cols, rows, sharedLook, Places.HERE, refreshKey = version to style)
            }
        }
        Text(
            "$cols x $rows",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        SectionTitle("Tips")
        listOf(
            "Resize: long-press a widget on your home screen and drag the dots on its edges. " +
                "Some phones (many Xiaomi and Huawei) can't resize, so add the size you want instead.",
            "Edit: tap a widget in Your widgets, or long-press it on your home screen and tap Settings.",
            "You can also add FahrenCel from your phone's own widget list, where each size is listed.",
        ).forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium) }
        Spacer(Modifier.height(16.dp))
    }
}

/** Faint outline of home-screen cells behind the growing sample widget. */
@Composable
private fun CellGrid(modifier: Modifier) {
    Canvas(modifier) {
        val cw = size.width / 4
        val ch = size.height / 3
        for (c in 0 until 4) {
            for (r in 0 until 3) {
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.22f),
                    topLeft = Offset(c * cw + 4f, r * ch + 4f),
                    size = Size(cw - 8f, ch - 8f),
                    cornerRadius = CornerRadius(16f),
                    style = Stroke(width = 2f),
                )
            }
        }
    }
}
