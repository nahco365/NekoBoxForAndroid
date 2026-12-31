package io.nekohasekai.sagernet.ui

import android.text.util.Linkify
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet

@Composable
internal fun AboutScreen(
    coreVersion: String,
    plugins: List<PluginVersion>,
    showBatteryOption: Boolean,
    license: String,
    checking: Boolean,
    update: Release?,
    onCheck: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onOpenRelease: (Release) -> Unit,
    onLink: (String) -> Unit,
    onPlugin: (PluginVersion) -> Unit,
    onBattery: () -> Unit
) {
    val repo = "https://github.com/MatsuriDayo/NekoBoxForAndroid"
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        LazyColumn(
            // The activity's connection button and stats bar overlay the content.
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                    Text(stringResource(R.string.app_name_long), style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(R.string.app_desc), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item {
                Surface(shape = MaterialTheme.shapes.large) {
                    Column {
                        AboutRow(R.drawable.ic_baseline_update_24, stringResource(R.string.app_version),
                            SagerNet.appVersionNameForDisplay) { onLink("$repo/releases") }
                        if (checking) LinearProgressIndicator(Modifier.fillMaxWidth())
                        TextButton(onClick = { onCheck(false) }, enabled = !checking,
                            modifier = Modifier.padding(horizontal = 16.dp)) {
                            Text(stringResource(R.string.check_update_release))
                        }
                        TextButton(onClick = { onCheck(true) }, enabled = !checking,
                            modifier = Modifier.padding(horizontal = 16.dp)) {
                            Text(stringResource(R.string.check_update_preview))
                        }
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        AboutRow(R.drawable.ic_baseline_layers_24, stringResource(R.string.version_x, "sing-box"),
                            coreVersion)
                        plugins.forEach { plugin ->
                            AboutRow(R.drawable.ic_baseline_nfc_24, stringResource(R.string.version_x, plugin.name),
                                plugin.version) { onPlugin(plugin) }
                        }
                        if (showBatteryOption) {
                            AboutRow(R.drawable.ic_baseline_running_with_errors_24,
                                stringResource(R.string.ignore_battery_optimizations),
                                stringResource(R.string.ignore_battery_optimizations_sum), onBattery)
                        }
                    }
                }
            }
            item {
                Section(stringResource(R.string.project)) {
                    AboutRow(R.drawable.ic_baseline_sanitizer_24, stringResource(R.string.github)) { onLink(repo) }
                    AboutRow(R.drawable.ic_qu_shadowsocks_foreground, stringResource(R.string.telegram)) {
                        onLink("https://t.me/MatsuriDayo")
                    }
                    AboutRow(R.drawable.ic_baseline_card_giftcard_24, stringResource(R.string.donate),
                        stringResource(R.string.donate_info)) {
                        onLink("https://matsuridayo.github.io/index_docs/#donate")
                    }
                }
            }
            item {
                Section(stringResource(R.string.license)) {
                    // Keep Android link detection and selectable license text.
                    val color = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        factory = { context ->
                            TextView(context).apply {
                                textSize = 13f
                                setTextIsSelectable(true)
                                autoLinkMask = Linkify.EMAIL_ADDRESSES or Linkify.WEB_URLS
                            }
                        },
                        update = {
                            it.setTextColor(color)
                            if (it.text.toString() != license) it.text = license
                        }
                    )
                }
            }
        }
    }
    if (update != null) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.update_dialog_title)) },
            text = { Text(stringResource(R.string.update_dialog_message,
                SagerNet.appVersionNameForDisplay, update.name)) },
            confirmButton = { TextButton(onClick = { onOpenRelease(update) }) { Text(stringResource(R.string.yes)) } },
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.no)) } }
        )
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Surface(shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth()) {
            Text(title, Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun AboutRow(@DrawableRes icon: Int, title: String, summary: String? = null, action: (() -> Unit)? = null) {
    ListItem(
        modifier = if (action != null) Modifier.clickable(role = Role.Button, onClick = action) else Modifier,
        headlineContent = { Text(title) },
        supportingContent = summary?.let { { Text(it) } },
        leadingContent = { Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary) }
    )
}
