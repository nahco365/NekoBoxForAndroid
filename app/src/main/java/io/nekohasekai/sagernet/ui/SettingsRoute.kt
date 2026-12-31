package io.nekohasekai.sagernet.ui

import android.content.Intent
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.core.app.ActivityCompat
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ui.compose.PaletteStyle
import io.nekohasekai.sagernet.ui.profile.ConfigEditActivity
import io.nekohasekai.sagernet.utils.Theme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class SettingsState(
    val values: Map<String, String>,
    val concurrency: Int,
    val logBuffer: Int,
    val dynamicColors: Boolean,
    val palette: PaletteStyle
)

@Composable
internal fun SettingsRoute(activity: MainActivity) {
    val settings = remember(activity) { SettingsController(activity) }
    LaunchedEffect(settings) { settings.load() }
    var resumed by remember(activity) { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        // Initial values are already loaded from a single snapshot on the IO dispatcher.
        if (resumed) settings.refreshEditors()
        resumed = true
    }
    SettingsScreen(settings.state, settings::change, settings::editConfig, settings::changeTheme)
}

private class SettingsController(private val activity: MainActivity) {
    var state by mutableStateOf<SettingsState?>(null)
        private set
    private val store get() = DataStore.configurationStore

    suspend fun load() {
        state = withContext(Dispatchers.IO) { readSettings() }
    }

    private fun needReload() {
        if (DataStore.serviceState.started) {
            activity.snackbar(R.string.need_reload).setAction(R.string.apply) {
                SagerNet.reloadService()
            }.show()
        }
    }

    private fun readSettings(): SettingsState {
        DataStore.initGlobal()
        val values = mutableMapOf<String, String>()
        var concurrency = 5
        var logBuffer = 50
        store.withReadSnapshot {
            // These two defaults used to be persisted by ListPreference inflation.
            if (store.getString(Key.SPEED_INTERVAL) == null) DataStore.speedInterval = 1000
            if (store.getString(Key.APP_TLS_VERSION) == null) DataStore.appTLSVersion = "1.2"
            for ((_, rows) in settingsSections) for (row in rows) {
                val key = row.key
                values[key] = when (row.kind) {
                    SettingKind.Toggle -> store.getBoolean(key, row.default.toBoolean()).toString()
                    SettingKind.Theme -> store.getInt(key, Theme.PINK_SSR).toString()
                    else -> store.getString(key) ?: row.default
                }
            }
            concurrency = DataStore.connectionTestConcurrent
            logBuffer = DataStore.logBufSize.takeIf { it > 0 } ?: 50
        }
        return SettingsState(values, concurrency, logBuffer, Theme.dynamicColorsEnabled,
            PaletteStyle.from(DataStore.dynamicPalette))
    }

    fun changeTheme(manual: Int, dynamic: Boolean, palette: PaletteStyle) {
        val current = state ?: return
        val manualChanged = !dynamic && manual.toString() != current.values[Key.APP_THEME]
        if (!manualChanged && dynamic == current.dynamicColors && (!dynamic || palette == current.palette)) return
        if (dynamic) DataStore.dynamicPalette = palette.name
        DataStore.dynamicColors = dynamic
        if (manualChanged) {
            DataStore.appTheme = manual
            app.setTheme(Theme.getTheme(manual))
            if (DataStore.serviceState.started) SagerNet.reloadService()
        }
        ActivityCompat.recreate(activity)
    }

    fun refreshEditors() {
        // The two editors persist their changes independently.
        val current = state ?: return
        val config = DataStore.globalCustomConfig
        state = current.copy(values = current.values + mapOf(
            Key.PROXY_APPS to DataStore.proxyApps.toString(),
            Key.GLOBAL_CUSTOM_CONFIG to config
        ))
        if (current.values[Key.GLOBAL_CUSTOM_CONFIG] != config) needReload()
    }

    fun editConfig() {
        activity.startActivity(Intent(activity, ConfigEditActivity::class.java).apply {
            putExtra("useConfigStore", "1")
            putExtra("key", Key.GLOBAL_CUSTOM_CONFIG)
        })
    }

    fun change(row: GlobalSetting, value: String, concurrency: Int?) {
        val current = state ?: return
        val key = row.key
        if (concurrency != null && concurrency != current.concurrency) {
            DataStore.connectionTestConcurrent = concurrency
            state = current.copy(concurrency = concurrency)
        }
        if (key == Key.LOG_BUF_SIZE) {
            DataStore.logBufSize = value.toInt()
            state = current.copy(logBuffer = value.toInt())
            activity.promptRestart()
            return
        }
        if (key == Key.PROXY_APPS) {
            if (value.toBoolean()) {
                DataStore.dirty = true
                DataStore.proxyApps = true
                state = current.copy(values = current.values + (key to "true"))
            }
            activity.startActivity(Intent(activity, AppManagerActivity::class.java))
            return
        }
        if (current.values[key] == value) return
        if (key == Key.SERVICE_MODE && DataStore.serviceState.started) SagerNet.stopService()
        when (row.kind) {
            SettingKind.Theme -> return // Handled by changeTheme with the palette selection.
            SettingKind.Toggle -> store.putBoolean(key, value.toBoolean())
            else -> store.putString(key, value)
        }
        state = current.copy(values = current.values + (key to value),
            concurrency = concurrency ?: current.concurrency)
        when (key) {
            Key.NIGHT_THEME -> {
                Theme.currentNightMode = value.toInt()
                Theme.applyNightTheme()
            }
            Key.LOG_LEVEL -> activity.promptRestart()
            Key.COMPACT_MODE -> activity.promptCompactModeRestart()
            Key.ENABLE_CLASH_API -> {
                activity.refreshNavMenu(value.toBoolean())
                needReload()
            }
            Key.MIXED_PORT, Key.APPEND_HTTP_PROXY, Key.SHOW_DIRECT_SPEED, Key.TRAFFIC_SNIFFING,
            Key.BYPASS_LAN, Key.BYPASS_LAN_IN_CORE, Key.MTU, Key.ENABLE_FAKEDNS, Key.REMOTE_DNS,
            Key.DIRECT_DNS, Key.ENABLE_DNS_ROUTING, Key.IPV6_MODE, Key.ALLOW_ACCESS,
            Key.RESOLVE_DESTINATION, Key.TUN_IMPLEMENTATION, Key.ACQUIRE_WAKE_LOCK,
            Key.SPEED_INTERVAL -> needReload()
        }
    }
}
