package io.nekohasekai.sagernet.ui

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Menu
import android.view.MenuItem
import android.widget.ImageView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.*
import io.nekohasekai.sagernet.ui.compose.FastScroll
import io.nekohasekai.sagernet.ui.compose.composePage
import io.nekohasekai.sagernet.utils.PackageCache
import kotlinx.coroutines.*
import moe.matsuri.nb4a.utils.NGUtil

abstract class AppSelectionActivity(private val proxyMode: Boolean) : ThemedActivity() {
    private class Entry(val info: ApplicationInfo, val label: String) {
        val uid = info.uid
        val name = info.packageName
        val system = info.flags and ApplicationInfo.FLAG_SYSTEM != 0
    }

    private var apps by mutableStateOf(emptyList<Entry>())
    private var selected by mutableStateOf(emptySet<Int>())
    private var bypass by mutableStateOf(false)
    private var proxyEnabled by mutableStateOf(false)
    private var loading by mutableStateOf(true)
    private var packages: String
        get() = if (proxyMode) DataStore.individual else DataStore.routePackages
        set(value) {
            if (proxyMode) DataStore.individual = value else DataStore.routePackages = value
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.layout_compose_page)
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.apply {
            setTitle(if (proxyMode) R.string.proxied_apps else R.string.select_apps)
            setDisplayHomeAsUpEnabled(true)
        }
        if (proxyMode) {
            proxyEnabled = DataStore.proxyApps
            bypass = DataStore.bypass
        }
        window.decorView.composePage { AppSelector() }
        lifecycleScope.launch {
            try {
                val (entries, saved) = withContext(Dispatchers.IO) {
                    PackageCache.reload()
                    val saved = packages.lines().toSet()
                    val entries = PackageCache.installedPackages.mapNotNull { (name, pkg) ->
                        if (name == BuildConfig.APPLICATION_ID) return@mapNotNull null
                        pkg.applicationInfo?.let { Entry(it, it.loadLabel(packageManager).toString()) }
                    }
                    entries to saved
                }
                apps = entries
                selectNames(saved)
            } catch (e: Exception) {
                ensureActive()
                snackbar(e.readableMessage).show()
            } finally {
                loading = false
                invalidateOptionsMenu()
            }
        }
    }

    private fun selectNames(names: Set<String>) {
        selected = apps.filter { it.name in names }.map { it.uid }.toSet()
        sortApps()
    }

    private fun sortApps() {
        apps = apps.sortedWith(compareBy({ it.uid !in selected }, { it.label }))
    }

    private fun applySelection(uids: Set<Int>, sort: Boolean = true) {
        selected = uids
        packages = apps.filter { it.uid in uids }.joinToString("\n") { it.name }
        if (sort) sortApps()
    }

    @Composable
    private fun AppSelector() {
        var query by rememberSaveable { mutableStateOf("") }
        var system by rememberSaveable { mutableStateOf(proxyMode) }
        val list = rememberLazyListState()
        val filtered = remember(apps, query, system) {
            apps.filter { (system || !it.system) && (it.label.contains(query, true) ||
                it.name.contains(query, true) || it.uid.toString().contains(query)) }
        }
        LaunchedEffect(query, system) { list.scrollToItem(0) }
        Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().padding(horizontal = 12.dp)) {
            if (proxyMode) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(R.string.off, R.string.route_proxy, R.string.bypass_apps).forEachIndexed { i, title ->
                        FilterChip(selected = i == (if (!proxyEnabled) 0 else if (bypass) 2 else 1), onClick = {
                            if (i == 0) {
                                DataStore.proxyApps = false
                                finish()
                            } else {
                                bypass = i == 2
                                DataStore.bypass = bypass
                                proxyEnabled = true
                                DataStore.proxyApps = true
                            }
                        }, label = { Text(stringResource(title)) })
                    }
                }
            }
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.search_apps)) })
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(system, { system = it })
                Text(stringResource(R.string.show_system_apps), Modifier.weight(1f))
                if (proxyMode) TextButton(enabled = apps.isNotEmpty(), onClick = ::autoSelect) {
                    Text(stringResource(R.string.auto_select_proxy_apps))
                }
            }
            when {
                loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                apps.isEmpty() -> {
                    Text(stringResource(R.string.app_list_permission_denied))
                    Button(onClick = {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", packageName, null)))
                    }) { Text(stringResource(R.string.open_app_settings)) }
                }
                else -> Box(Modifier.weight(1f)) {
                    LazyColumn(Modifier.fillMaxSize(), state = list) {
                        items(filtered, key = { it.name }) { entry ->
                            val checked = entry.uid in selected
                            Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox) {
                                applySelection(if (it) selected + entry.uid else selected - entry.uid, false)
                            }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                val icon by produceState<android.graphics.drawable.Drawable?>(null, entry) {
                                    value = withContext(Dispatchers.IO) { entry.info.loadIcon(packageManager) }
                                }
                                AndroidView(factory = { ImageView(it) }, modifier = Modifier.size(40.dp),
                                    update = { it.setImageDrawable(icon) })
                                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                    Text(entry.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(entry.name + " (" + entry.uid + ")", style = MaterialTheme.typography.bodySmall)
                                }
                                Checkbox(checked, null)
                            }
                        }
                    }
                    FastScroll(list, filtered.size)
                }
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(if (proxyMode) R.menu.per_app_proxy_menu else R.menu.app_list_menu, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        for (i in 0 until menu.size()) menu.getItem(i).isEnabled = apps.isNotEmpty()
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_invert_selections -> applySelection(apps.map { it.uid }.toSet() - selected)
            R.id.action_clear_selections -> applySelection(emptySet())
            R.id.action_export_clipboard -> {
                val ok = SagerNet.trySetPrimaryClip("$bypass\n$packages")
                snackbar(getString(if (ok) R.string.action_export_msg else R.string.action_export_err)).show()
            }
            R.id.action_import_clipboard -> {
                val raw = SagerNet.clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                val mode = raw.substringBefore('\n').trim().toBooleanStrictOrNull()
                if (mode == null || '\n' !in raw) {
                    snackbar(getString(R.string.action_import_err)).show()
                    return true
                }
                if (proxyMode) {
                    bypass = mode
                    DataStore.bypass = bypass
                }
                packages = raw.substringAfter('\n')
                selectNames(packages.lines().toSet())
                snackbar(getString(R.string.action_import_msg)).show()
            }
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    private fun autoSelect() {
        MaterialAlertDialogBuilder(this).setTitle(R.string.confirm)
            .setMessage(R.string.auto_select_proxy_apps_message)
            .setPositiveButton(R.string.yes) { _, _ ->
                lifecycleScope.launch {
                    try {
                        val names = withContext(Dispatchers.IO) {
                            NGUtil.readTextFromAssets(app, "proxy_packagename.txt").lines().toSet()
                        }
                        val proxy = apps.filter { it.name in names || it.uid == 1000 }.map { it.uid }.toSet()
                        applySelection(if (bypass) apps.map { it.uid }.toSet() - proxy else proxy)
                    } catch (e: Exception) {
                        ensureActive()
                        snackbar(e.readableMessage).show()
                    }
                }
            }
            .setNegativeButton(R.string.no, null).show()
    }

    override fun snackbarInternal(text: CharSequence): Snackbar =
        Snackbar.make(findViewById(R.id.page_content), text, Snackbar.LENGTH_LONG)

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}
