@file:OptIn(ExperimentalMaterial3Api::class)

package com.fahrencel.app

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

private data class Tab(val title: String, val icon: Int)

private val tabs = listOf(
    Tab("Widgets", R.drawable.ic_widgets),
    Tab("Weather", R.drawable.ic_partly_cloudy_day),
    Tab("Settings", R.drawable.ic_settings),
)

/** Opens the widget editor for one widget on the home screen. */
fun openWidgetEditor(ctx: Context, appWidgetId: Int) {
    ctx.startActivity(
        Intent(ctx, WidgetConfigActivity::class.java)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
    )
}

@Composable
fun DualWeatherApp(onRefresh: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var kelvin by remember { mutableStateOf(AppPrefs.kelvin(ctx)) }
    var isPro by remember { mutableStateOf(Pro.isPro(ctx)) }
    var showPro by remember { mutableStateOf(false) }

    // A widget was just added from inside the app: open its editor once we're back on screen.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            WidgetPrefs.pendingEdit.collect {
                WidgetPrefs.takePendingEdit(ctx)?.let { openWidgetEditor(ctx, it) }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { if (tab == 2) Text("Settings") else BrandTitle() },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = { Icon(painterResource(t.icon), contentDescription = null) },
                        label = { Text(t.title) },
                    )
                }
            }
        },
    ) { padding ->
        Box(
            Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            when (tab) {
                0 -> WidgetsTab(isPro)
                1 -> WeatherTab(kelvin, isPro, onRefresh) { showPro = true }
                else -> SettingsTab(
                    kelvin = kelvin,
                    isPro = isPro,
                    onKelvin = {
                        kelvin = it
                        AppPrefs.setKelvin(ctx, it)
                        scope.launch { WidgetUpdater.refreshAll(ctx) }
                    },
                    onPro = {
                        isPro = it
                        if (it) WidgetPrefs.keepShared(ctx)
                        Pro.setDevUnlock(ctx, it)
                        scope.launch {
                            WidgetUpdater.refreshAll(ctx)
                            // Fetches the sea and river data that comes with Pro.
                            if (it) WeatherScheduler.refreshNow(ctx, allPlaces = true, minAgeMin = 10)
                        }
                    },
                    onRefresh = onRefresh,
                )
            }
        }
    }

    if (showPro) ProDialog { showPro = false }
}
