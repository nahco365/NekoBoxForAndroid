package io.nekohasekai.sagernet.ui

import android.content.Intent
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.core.net.toUri
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.*
import io.nekohasekai.sagernet.plugin.PluginManager.loadString
import io.nekohasekai.sagernet.utils.PackageCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import libcore.Libcore
import moe.matsuri.nb4a.plugin.Plugins
import moe.matsuri.nb4a.utils.Util
import org.json.JSONObject

internal data class PluginVersion(val name: String, val version: String, val packageName: String)
internal data class Release(val name: String, val url: String)

@Composable
internal fun AboutRoute() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var showBatteryOption by remember { mutableStateOf(false) }
    var plugins by remember { mutableStateOf(emptyList<PluginVersion>()) }
    var license by remember { mutableStateOf("") }
    var update by remember { mutableStateOf<Release?>(null) }
    var checking by remember { mutableStateOf(false) }
    val coreVersion = remember { Libcore.versionBox() }

    LaunchedEffect(context) {
        license = withContext(Dispatchers.IO) {
            context.assets.open("LICENSE").bufferedReader().use { it.readText() }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        showBatteryOption = !requireNotNull(app.getSystemService(PowerManager::class.java))
            .isIgnoringBatteryOptimizations(app.packageName)
        scope.launch {
            plugins = withContext(Dispatchers.IO) {
                PackageCache.awaitLoadSync()
                PackageCache.installedPluginPackages.values.mapNotNull { pkg ->
                    try {
                        val id = pkg.providers?.firstOrNull()?.loadString(Plugins.METADATA_KEY_ID)
                        if (id.isNullOrBlank()) return@mapNotNull null
                        val provider = Plugins.displayExeProvider(pkg.packageName)
                        PluginVersion("$id ($provider)", "v${pkg.versionName}", pkg.packageName)
                    } catch (e: Exception) {
                        Logs.w(e)
                        null
                    }
                }
            }
        }
    }

    fun checkUpdate(preview: Boolean) {
        if (checking) return
        checking = true
        scope.launch {
            try {
                val release = withContext(Dispatchers.IO) {
                    val client = Libcore.newHttpClient().apply {
                        modernTLS()
                        trySocks5(DataStore.mixedPort)
                    }
                    val path = if (preview) "tags/preview" else "latest"
                    val response = client.newRequest().apply {
                        setURL("https://api.github.com/repos/MatsuriDayo/NekoBoxForAndroid/releases/$path")
                    }.execute()
                    val json = JSONObject(Util.getStringBox(response.contentString))
                    Release(json.getString("name"), json.getString("html_url"))
                }
                val newer = when {
                    !isPreview -> !release.name.contains(BuildConfig.VERSION_NAME)
                    preview -> release.name != BuildConfig.PRE_VERSION_NAME
                    else -> release.name != BuildConfig.VERSION_NAME
                }
                if (release.name.isNotBlank() && newer) update = release
                else Toast.makeText(app, R.string.check_update_no, Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logs.w(e)
                Toast.makeText(app, e.readableMessage, Toast.LENGTH_SHORT).show()
            } finally {
                checking = false
            }
        }
    }
    AboutScreen(
        coreVersion, plugins, showBatteryOption, license, checking, update,
        onCheck = ::checkUpdate,
        onDismiss = { update = null },
        onOpenRelease = {
            update = null
            context.startActivity(Intent(Intent.ACTION_VIEW, it.url.toUri()))
        },
        onLink = { context.launchCustomTab(it) },
        onPlugin = {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", it.packageName, null)))
        },
        onBattery = {
            context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                "package:${app.packageName}".toUri()))
        }
    )
}
