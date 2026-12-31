package io.nekohasekai.sagernet.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.WarpDevice
import io.nekohasekai.sagernet.ui.protocol.OutboundTemplate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetAddress

internal object WarpSettings {
    fun invalid(form: OutboundTemplate, input: Map<String, String>) =
        form.fields.firstOrNull { !valid(it, input) }

    fun valid(field: OutboundTemplate.Field, input: Map<String, String>): Boolean {
        val value = input.getValue(field.path)
        if (!field.valid(value)) return false
        return when (field.path) {
            "account" -> Regex("[a-f0-9]{32}").matches(value)
            "endpoint" -> {
                if (value.isEmpty()) return input["http_version"] != "h2" || input["ip_version"] != "6"
                // Never resolve typed host names on the UI thread.
                if (':' !in value && !Regex("""(?:[0-9]{1,3}\.){3}[0-9]{1,3}""").matches(value)) return false
                if (!Regex("[0-9a-fA-F:.]+").matches(value)) return false
                val ip = runCatching { InetAddress.getByName(value) }.getOrNull() ?: return false
                !ip.isLoopbackAddress && !ip.isSiteLocalAddress && !ip.isAnyLocalAddress &&
                    !ip.isLinkLocalAddress && !ip.isMulticastAddress &&
                    (ip.address.size != 16 || (ip.address[0].toInt() and 254) != 252) &&
                    (input["ip_version"] == "auto" || (input["ip_version"] == "4") == (ip.address.size == 4))
            }
            "sni" -> value.length <= 253 && value.split('.').all {
                it.length in 1..63 && !it.startsWith('-') && !it.endsWith('-') &&
                    Regex("[A-Za-z0-9-]+").matches(it)
            }
            "mtu" -> value.toIntOrNull() in 1280..1350
            "keep_alive" -> value.isEmpty() || value.toIntOrNull() in 5..120
            "timeout" -> value.toIntOrNull() in 2..30
            else -> true
        }
    }
}

@Composable
internal fun WarpSection(title: Int, content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
internal fun WarpChoice(title: Int, value: String, options: List<Pair<String, String>>, onChange: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        Surface(onClick = { expanded = true }, enabled = options.isNotEmpty(),
            shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(title), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(options.firstOrNull { it.first == value }?.second ?: stringResource(R.string.warp_missing))
                }
                Text("▾")
            }
        }
        DropdownMenu(expanded, { expanded = false }) {
            options.forEach { (key, label) ->
                DropdownMenuItem(text = { Text(label) }, onClick = { expanded = false; onChange(key) })
            }
        }
    }
}

@Composable
internal fun WarpNodeEditor(form: OutboundTemplate, initial: Map<String, String>, update: (Map<String, String>) -> Unit) {
    val context = LocalContext.current.applicationContext
    val values = remember(form) { mutableStateMapOf<String, String>().apply { putAll(initial) } }
    var ready by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(context) {
        ready = withContext(Dispatchers.IO) {
            WarpDevice.accounts(context).filter { WarpDevice(it).state(context) == WarpDevice.State.Ready }
        }
    }
    fun change(key: String, value: String) {
        values[key] = value
        update(values.toMap())
    }
    WarpChoice(R.string.warp_account, values.getValue("account"), ready.map { it to "WARP · ${it.take(8)}" }) {
        change("account", it)
    }
    WarpNetwork(form, values, ::change)
}

@Composable
internal fun WarpNetwork(form: OutboundTemplate, values: Map<String, String>, change: (String, String) -> Unit) {
    val fields = remember(form) { form.fields.associateBy { it.path } }
    val quic = values["http_version"] != "h2"
    @Composable fun choice(key: String, title: Int) {
        val choices = fields.getValue(key).choices.map { v ->
            v to when (v) {
                "auto" -> stringResource(if (key == "http_version") R.string.warp_auto_http else R.string.warp_auto)
                "h3" -> "HTTP/3"
                "h2" -> "HTTP/2"
                "cubic" -> "Cubic"
                "reno" -> "Reno"
                "bbr" -> "BBR"
                else -> if (key == "ip_version") "IPv$v" else v
            }
        }
        WarpChoice(title, values.getValue(key), choices) { change(key, it) }
    }
    @Composable fun field(key: String, title: Int) {
        val spec = fields.getValue(key)
        val valid = WarpSettings.valid(spec, values)
        val numeric = spec.kind != OutboundTemplate.Kind.TEXT
        OutlinedTextField(values.getValue(key), { change(key, it.trim()) }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(title)) }, singleLine = true, isError = !valid,
            keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Uri))
        if (!valid) Text(stringResource(R.string.warp_invalid), color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall)
    }
    WarpSection(R.string.warp_network) {
        choice("ip_version", R.string.warp_ip_version)
        field("endpoint", R.string.warp_endpoint)
        Text(stringResource(R.string.warp_endpoint_hint), style = MaterialTheme.typography.bodySmall)
        field("port", R.string.warp_port)
        choice("http_version", R.string.warp_http_version)
        if (quic) choice("congestion", R.string.warp_congestion)
        choice("connections", R.string.warp_connections)
        Text(stringResource(R.string.warp_mux_info), style = MaterialTheme.typography.bodySmall)
    }
    WarpSection(R.string.warp_details) {
        field("sni", R.string.warp_sni)
        Text(stringResource(R.string.warp_pinned), style = MaterialTheme.typography.bodySmall)
    }
    WarpSection(R.string.warp_advanced) {
        field("mtu", R.string.warp_mtu)
        if (quic) field("keep_alive", R.string.warp_keep_alive)
        field("timeout", R.string.warp_timeout)
        TextButton(onClick = {
            form.values(form.initialJson()).forEach { (k, v) -> if (k != "account") change(k, v) }
        }) { Text(stringResource(R.string.warp_reset)) }
    }
}
