@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.fahrencel.app

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

/**
 * The widget editor. Opens when a widget is added (from the app or the phone's widget
 * list), from "Your widgets" in the app, and from the widget's long-press "Settings".
 */
class WidgetConfigActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        // The widget stays on the home screen even if this screen is closed with Back.
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        // Already editing it, so the app doesn't need to open the editor again.
        WidgetPrefs.clearPendingEdit(this, widgetId)
        // Make sure background updates are running for a newly added widget.
        WeatherScheduler.schedulePeriodic(this)

        enableEdgeToEdge()
        setContent {
            AppTheme { WidgetEditorScreen(widgetId) { finish() } }
        }
    }
}

private enum class EditorSection(val label: String) { PLACE("Place"), LOOK("Look"), LAYOUT("Layout") }

@Composable
private fun WidgetEditorScreen(widgetId: Int, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val isPro = remember { Pro.isPro(ctx) }
    var section by rememberSaveable { mutableStateOf(EditorSection.PLACE) }
    var showSearch by remember { mutableStateOf(false) }
    var showPro by remember { mutableStateOf(false) }
    var toRemove by remember { mutableStateOf<Place?>(null) }
    val version by WeatherStore.version.collectAsStateWithLifecycle()
    val cells = remember { PlacedWidgets.cells(ctx, widgetId) }

    // ---- Place
    var placesTick by remember { mutableIntStateOf(0) }
    val places = remember(placesTick) { Places.all(ctx) }
    var placeId by remember { mutableStateOf(WidgetPrefs.placeFor(ctx, widgetId)) }

    // ---- Design (look, layout, font): this widget's own (Pro), or the one shared by the other widgets
    val dark = isSystemInDarkTheme()
    var follow by remember { mutableStateOf(ThemeStore.followSystem(ctx)) }
    var own by remember {
        val hasOwn = ThemeStore.forWidget(ctx, widgetId) != null || WidgetPrefs.styleFor(ctx, widgetId) != null
        // New widgets start on their own, unless the shared look switches with the phone's light/dark mode.
        mutableStateOf(isPro && (hasOwn || !(follow || WidgetPrefs.usesShared(ctx, widgetId))))
    }
    var ownLook by remember {
        mutableStateOf(ThemeStore.looks(ctx, widgetId).let { if (dark) it.night else it.day })
    }
    var ownStyle by remember { mutableStateOf(WidgetPrefs.styleFor(ctx, widgetId) ?: StyleStore.get(ctx)) }
    var sharedStyle by remember { mutableStateOf(StyleStore.get(ctx)) }
    var editingDark by remember { mutableStateOf(false) }
    var lightLook by remember { mutableStateOf(ThemeStore.global(ctx)) }
    var darkLook by remember { mutableStateOf(ThemeStore.dark(ctx)) }
    var draft by remember { mutableStateOf<WidgetTheme?>(null) }

    /** Saves the whole design, so later changes to the shared one can't reach this widget. */
    fun saveOwn() {
        ThemeStore.setForWidget(ctx, widgetId, ownLook)
        WidgetPrefs.setStyle(ctx, widgetId, ownStyle)
    }
    LaunchedEffect(Unit) { if (own) saveOwn() }

    val sharedSlot = if (follow && editingDark) darkLook else lightLook
    val currentLook = if (own) ownLook else sharedSlot
    val previewLook = draft ?: currentLook
    val style = if (own) ownStyle else sharedStyle

    /** Redraws this widget, or all of them when a change can affect several. */
    fun redraw(all: Boolean = !own) {
        val app = ctx.applicationContext
        AppScope.launch { if (all) WidgetUpdater.refreshAll(app) else WidgetUpdater.refresh(app, widgetId) }
    }

    // Shared changes also go into ownLook and ownStyle, so turning the switch on keeps what this widget shows.
    fun saveLook(t: WidgetTheme) {
        if (own || !follow || editingDark == dark) ownLook = t
        when {
            own -> saveOwn()
            follow && editingDark -> {
                darkLook = t
                ThemeStore.setDark(ctx, t)
            }
            else -> {
                lightLook = t
                ThemeStore.setGlobal(ctx, t)
            }
        }
        redraw()
    }

    fun saveStyle(s: WidgetStyle) {
        ownStyle = s
        if (own) {
            saveOwn()
        } else {
            sharedStyle = s
            StyleStore.set(ctx, s)
        }
        redraw()
    }

    fun choosePlace(id: String) {
        placeId = id
        WidgetPrefs.setPlace(ctx, widgetId, id)
        redraw()
        // Cities that aren't on a widget aren't refreshed in the background, so this one may be old.
        WeatherScheduler.refreshIfOld(ctx)
    }

    val pickPhoto = rememberPhotoPicker { name ->
        val d = draft
        if (d != null) draft = d.copy(bgMode = BgMode.PHOTO, photo = name) else saveLook(Themes.PHOTO.copy(photo = name))
    }
    val choosePhoto: () -> Unit = { if (isPro) pickPhoto() else showPro = true }

    /** Shown above both Look and Layout, since it decides which widgets their changes reach. */
    val ownSwitch = @Composable {
        if (isPro) {
            SwitchRow(
                "Design only this widget",
                if (own) "Look, layout and font changes stay on this widget" else "Changes apply to every widget with this off",
                own,
            ) { on ->
                own = on
                draft = null
                if (on) saveOwn() else WidgetPrefs.useShared(ctx, widgetId)
                redraw()
            }
        } else {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("Changes here apply to all your widgets.", style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { showPro = true }) { Text("Pro lets each widget have its own") }
                }
            }
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Edit widget") }) },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Button(
                    onClick = {
                        draft?.let { saveLook(it) } // "Done" keeps a custom look even if "Apply" wasn't tapped
                        onDone()
                    },
                    modifier = Modifier
                        .navigationBarsPadding() // stay above the phone's own buttons
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) { Text("Done") }
            }
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            // Pinned live preview of this widget, plus the section switcher.
            Surface(tonalElevation = 2.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Wallpaper {
                        LiveWidgetPreview(
                            cols = cells.first,
                            rows = cells.second,
                            theme = previewLook,
                            placeId = placeId,
                            refreshKey = version,
                            style = style,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        EditorSection.values().forEach { s ->
                            FilterChip(
                                selected = section == s,
                                onClick = { section = s },
                                label = { Text(s.label) },
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (section) {
                    EditorSection.PLACE -> {
                        SectionTitle("Which place this widget shows")
                        places.forEach { p ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { choosePlace(p.id) },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = placeId == p.id, onClick = { choosePlace(p.id) })
                                Text(
                                    if (p.isHere) "My location (${p.name})" else p.fullName,
                                    modifier = Modifier.weight(1f),
                                )
                                if (!p.isHere) {
                                    IconButton(onClick = { toRemove = p }) {
                                        Icon(
                                            painterResource(R.drawable.ic_delete),
                                            contentDescription = "Remove ${p.name}",
                                        )
                                    }
                                }
                            }
                        }
                        TextButton(onClick = { if (Places.canAddMore(ctx)) showSearch = true else showPro = true }) {
                            Text("+ Add a city")
                        }
                    }

                    EditorSection.LOOK -> {
                        ownSwitch()

                        if (!own) {
                            SwitchRow(
                                "Match phone's light/dark mode",
                                "One look in light mode, another in dark mode",
                                follow,
                            ) { on ->
                                ThemeStore.setFollowSystem(ctx, on)
                                follow = on
                                lightLook = ThemeStore.global(ctx)
                                darkLook = ThemeStore.dark(ctx)
                                ownLook = if (on && dark) darkLook else lightLook
                                editingDark = false
                                draft = null
                                redraw()
                            }
                            if (follow) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(
                                        selected = !editingDark,
                                        onClick = { editingDark = false; draft = null },
                                        label = { Text("Light-mode look") },
                                    )
                                    FilterChip(
                                        selected = editingDark,
                                        onClick = { editingDark = true; draft = null },
                                        label = { Text("Dark-mode look") },
                                    )
                                }
                            }
                        }

                        PresetGrid(
                            selected = previewLook,
                            isPro = isPro,
                            onPick = { t ->
                                if (t.premium && !isPro) {
                                    showPro = true
                                } else {
                                    draft = null
                                    saveLook(t)
                                }
                            },
                            onPhoto = choosePhoto,
                        )

                        val d = draft
                        if (d == null) {
                            OutlinedButton(onClick = { if (isPro) draft = currentLook.asCustom() else showPro = true }) {
                                Text(if (isPro) "Customize colors, shapes and border…" else "Customize… (Pro)")
                            }
                        } else {
                            EditorApplyCancel(onApply = { saveLook(d); draft = null }, onCancel = { draft = null })
                            ThemeEditor(d, onChange = { draft = it }, onPickPhoto = choosePhoto)
                            EditorApplyCancel(onApply = { saveLook(d); draft = null }, onCancel = { draft = null })
                        }
                    }

                    EditorSection.LAYOUT -> {
                        ownSwitch()
                        StyleEditor(s = style, isPro = isPro, onChange = ::saveStyle, onLocked = { showPro = true })
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showSearch) {
        PlaceSearchDialog(
            onPicked = { p ->
                Places.add(ctx, p)
                showSearch = false
                placesTick++
                choosePlace(p.id)
            },
            onDismiss = { showSearch = false },
        )
    }
    toRemove?.let { p ->
        ConfirmRemoveCityDialog(
            place = p,
            onConfirm = {
                Places.remove(ctx, p.id)
                toRemove = null
                placesTick++
                if (placeId == p.id) choosePlace(Places.HERE)
                redraw(all = true) // other widgets may show this city too
            },
            onDismiss = { toRemove = null },
        )
    }
    if (showPro) ProDialog { showPro = false }
}

@Composable
private fun EditorApplyCancel(onApply: () -> Unit, onCancel: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onApply) { Text("Apply") }
        TextButton(onClick = onCancel) { Text("Cancel") }
    }
}
