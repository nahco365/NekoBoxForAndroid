package io.nekohasekai.sagernet.ui

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.nekohasekai.sagernet.GroupType
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.database.*
import io.nekohasekai.sagernet.database.WarpDevice.State
import io.nekohasekai.sagernet.ui.protocol.ProtocolEditors
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import moe.matsuri.nb4a.proxy.config.ConfigBean

private val warpLock = Mutex()

internal fun warpTestFailure(context: android.content.Context, reason: String): String {
    val message = when {
        "pin mismatch" in reason -> R.string.warp_pin_error
        "client certificate rejected" in reason || "HTTP 403" in reason || "HTTP 401" in reason -> R.string.warp_auth_error
        "no matching endpoint" in reason -> R.string.warp_no_endpoint
        "invalid device data" in reason -> R.string.warp_unreadable
        "timeout" in reason || "deadline exceeded" in reason -> R.string.warp_connect_timeout
        "datagrams unavailable" in reason -> R.string.warp_no_datagrams
        else -> R.string.warp_test_failed
    }
    // Only include known protocol labels and numeric status codes, never raw exceptions.
    val paths = Regex("""h([23])/v([46])(?: (TCP|TLS|UDP|QUIC|SETTINGS|CONNECT))?(?: HTTP (\d{3}))?""").findAll(reason).map {
        val (http, ip, stage, status) = it.destructured
        listOf("HTTP/$http IPv$ip", stage, status).filter { it.isNotEmpty() }.joinToString(" ")
    }.joinToString(" · ")
    return context.getString(message) + if (paths.isBlank()) "" else "\n$paths"
}

@Composable
internal fun WarpTool(open: () -> Unit) {
    var consent by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val prefs = remember { context.getSharedPreferences("warp_selection", 0) }
    Text("Cloudflare WARP", style = MaterialTheme.typography.titleLarge)
    Text(stringResource(R.string.warp_summary))
    Button(onClick = {
        if (prefs.getBoolean("terms_v1", false)) open() else consent = true
    }) { Text(stringResource(R.string.warp_configure)) }
    if (consent) AlertDialog(onDismissRequest = { consent = false },
        title = { Text(stringResource(R.string.warp_terms_title)) },
        text = {
            Column {
                Text(stringResource(R.string.warp_terms_info))
                TextButton(onClick = {
                    runCatching { uri.openUri(context.getString(R.string.warp_terms_url)) }.onFailure {
                        Toast.makeText(context, R.string.warp_terms_url, Toast.LENGTH_LONG).show()
                    }
                }) { Text(stringResource(R.string.warp_terms)) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                prefs.edit().putBoolean("terms_v1", true).apply()
                consent = false
                open()
            }) { Text(stringResource(R.string.warp_agree_enter)) }
        },
        dismissButton = {
            TextButton(onClick = { consent = false }) { Text(stringResource(android.R.string.cancel)) }
        })
}

private data class WarpSnapshot(
    val accounts: List<String>, val selected: WarpDevice?, val state: State, val groups: List<ProxyGroup>
)

@Composable
internal fun WarpConfiguration(back: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val prefs = remember { context.getSharedPreferences("warp_selection", 0) }
    val scope = rememberCoroutineScope()
    val form = remember { ProtocolEditors.templates.getValue("usque") }
    var snapshot by remember { mutableStateOf(WarpSnapshot(emptyList(), null, State.Missing, emptyList())) }
    var busy by remember { mutableStateOf(true) }
    var license by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf(false) }
    var target by rememberSaveable { mutableLongStateOf(0L) }
    var groupName by rememberSaveable { mutableStateOf("WARP") }
    var name by rememberSaveable { mutableStateOf("WARP") }
    var message by remember { mutableStateOf("") }
    val values = remember { mutableStateMapOf<String, String>().apply { putAll(form.values(form.initialJson())) } }
    val device = snapshot.selected
    val ready = snapshot.state == State.Ready && device != null

    fun notifyResult(text: String) {
        message = text
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }

    suspend fun refresh(preferred: String? = null) {
        val loaded = withContext(Dispatchers.IO) {
            warpLock.withLock {
                val ids = WarpDevice.accounts(context)
                val selected = listOfNotNull(preferred, prefs.getString("id", null)).firstOrNull { it in ids }
                    ?: ids.lastOrNull()
                prefs.edit().putString("id", selected).apply()
                val account = selected?.let(::WarpDevice)
                WarpSnapshot(ids, account, account?.state(context) ?: State.Missing,
                    SagerDatabase.groupDao.allGroups().filter { it.type == GroupType.BASIC })
            }
        }
        if (loaded.selected?.id != device?.id || busy && snapshot.accounts.isEmpty()) {
            val saved = prefs.getString("network", null)
            if (device == null && saved != null) runCatching { values.putAll(form.values(saved)) }
            values["account"] = loaded.selected?.id.orEmpty()
        }
        snapshot = loaded
        busy = false
    }

    LaunchedEffect(Unit) { refresh() }
    fun perform(account: WarpDevice, failure: Int, action: suspend () -> String) {
        if (busy) return
        busy = true
        message = ""
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { warpLock.withLock { action() } }
                license = ""
                notifyResult(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notifyResult(if (failure == R.string.warp_test_failed)
                    warpTestFailure(context, e.message.orEmpty()) else context.getString(failure))
            } finally {
                refresh(account.id)
            }
        }
    }

    val key = license.trim()
    val validLicense = WarpDevice.validLicense.matches(key)
    val validNetwork = form.fields.filter { it.path != "account" }.all { WarpSettings.valid(it, values) }
    val config = if (ready && validNetwork) form.apply(form.initialJson(), values) else null
    fun register() {
        val newAccount = WarpDevice(UUID.randomUUID().toString().replace("-", ""))
        perform(newAccount, R.string.warp_register_failed) {
            newAccount.register(context, prefs.getBoolean("terms_v1", false))
            if (key.isNotEmpty()) {
                try { newAccount.bind(context, key) }
                catch (_: Exception) { return@perform context.getString(R.string.warp_bind_failed) }
            }
            context.getString(if (key.isEmpty()) R.string.warp_registered else R.string.warp_bound)
        }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()
        .verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = back) { Text("‹  " + stringResource(R.string.warp_back)) }
        Text("Cloudflare WARP", style = MaterialTheme.typography.headlineSmall)
        WarpSection(R.string.warp_account) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (device != null && !busy) {
                WarpChoice(R.string.warp_account, device.id, snapshot.accounts.map { it to "WARP · ${it.take(8)}" }) {
                    busy = true
                    license = ""
                    message = ""
                    scope.launch { refresh(it) }
                }
                when (snapshot.state) {
                    State.Pending -> {
                        Text(stringResource(R.string.warp_pending))
                        Button(onClick = {
                            perform(device, R.string.warp_enroll_failed) {
                                device.enroll(context)
                                context.getString(R.string.warp_ready)
                            }
                        }) { Text(stringResource(R.string.warp_resume)) }
                    }
                    State.Ready -> Text(stringResource(R.string.warp_ready))
                    State.Unreadable -> Text(stringResource(R.string.warp_unreadable), color = MaterialTheme.colorScheme.error)
                    State.Missing -> Unit
                }
            }
            Text(stringResource(R.string.warp_local), style = MaterialTheme.typography.bodySmall)
            OutlinedButton(enabled = !busy && key.isEmpty(), onClick = { register() }) {
                Text(stringResource(if (device == null) R.string.warp_register else R.string.warp_add))
            }
            if (device != null) TextButton(enabled = !busy, onClick = { removing = true }) {
                Text(stringResource(R.string.warp_forget), color = MaterialTheme.colorScheme.error)
            }
        }
        WarpSection(R.string.warp_license_section) {
            Text(stringResource(R.string.warp_license_help), style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(license, { license = it }, Modifier.fillMaxWidth(), enabled = !busy,
                label = { Text(stringResource(R.string.warp_optional)) },
                placeholder = { Text("XXXXXXXX-XXXXXXXX-XXXXXXXX") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                singleLine = true, isError = key.isNotEmpty() && !validLicense)
            if (device != null && ready) OutlinedButton(enabled = validLicense && !busy, onClick = {
                perform(device, R.string.warp_bind_failed) {
                    device.bind(context, key)
                    context.getString(R.string.warp_bound)
                }
            }) { Text(stringResource(R.string.warp_bind)) }
            TextButton(enabled = validLicense && !busy, onClick = { register() }) {
                Text(stringResource(R.string.warp_register_bind))
            }
        }
        WarpNetwork(form, values) { field, value ->
            values[field] = value
            if (values["http_version"] == "h2" && !WarpSettings.valid(form.fields.first { it.path == "keep_alive" }, values)) {
                values["keep_alive"] = "30"
            }
            val defaults = values.toMap() + ("account" to "local")
            if (form.fields.all { it.valid(defaults.getValue(it.path)) }) {
                prefs.edit().putString("network", form.apply(form.initialJson(), defaults)).apply()
            }
        }
        OutlinedButton(enabled = config != null && !busy, modifier = Modifier.fillMaxWidth(), onClick = {
            if (DataStore.serviceState != BaseService.State.Stopped) notifyResult(context.getString(R.string.warp_disconnect))
            else if (device != null && config != null) perform(device, R.string.warp_test_failed) {
                val http = device.test(context, config)
                context.getString(if (http == "h2") R.string.warp_h2_ok else R.string.warp_h3_ok)
            }
        }) { Text(stringResource(R.string.warp_test)) }
        WarpSection(R.string.warp_destination) {
            WarpChoice(R.string.warp_group, target.toString(),
                listOf("0" to stringResource(R.string.warp_group_new)) +
                    snapshot.groups.map { it.id.toString() to it.displayName() }) { target = it.toLong() }
            val duplicate = target == 0L && snapshot.groups.any { it.displayName() == groupName.trim() }
            if (target == 0L) {
                OutlinedTextField(groupName, { groupName = it }, Modifier.fillMaxWidth(),
                    singleLine = true, label = { Text(stringResource(R.string.warp_group_name)) }, isError = duplicate)
                if (duplicate) Text(stringResource(R.string.warp_name_used), color = MaterialTheme.colorScheme.error)
            }
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.warp_node_name)) })
            if (!ready) Text(stringResource(R.string.warp_select_ready))
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Button(enabled = !busy && config != null && name.isNotBlank() && !duplicate &&
                (target != 0L || groupName.isNotBlank()), modifier = Modifier.fillMaxWidth(), onClick = {
                if (device == null || config == null) return@Button
                val groupId = target
                val title = groupName.trim()
                val node = name.trim()
                perform(device, R.string.warp_group_failed) {
                    check(device.state(context) == State.Ready)
                    val group = addWarpProfile(groupId, title, node, config)
                    withContext(Dispatchers.Main) { target = group.id }
                    context.getString(R.string.warp_added, group.displayName())
                }
            }) { Text(stringResource(R.string.warp_add_node)) }
            if (message.isNotBlank()) Text(message)
        }
        Spacer(Modifier.height(154.dp))
    }
    if (removing && device != null) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text(stringResource(R.string.warp_forget)) },
        text = { Text(stringResource(R.string.warp_forget_message, device.id.take(8)) + "\n" + stringResource(R.string.warp_local)) },
        confirmButton = { TextButton(onClick = {
            removing = false
            perform(device, R.string.warp_forget_failed) {
                device.forget(context)
                context.getString(R.string.warp_forget)
            }
        }) { Text(stringResource(R.string.warp_forget)) } },
        dismissButton = { TextButton(onClick = { removing = false }) { Text(stringResource(android.R.string.cancel)) } })
}

// Commit a new group and its first node together, then notify the active lists.
private suspend fun addWarpProfile(groupId: Long, title: String, node: String, json: String): ProxyGroup {
    val groups = SagerDatabase.groupDao
    val profiles = SagerDatabase.proxyDao
    val bean = ConfigBean().apply { initializeDefaultValues(); type = 1; name = node; config = json }
    val (group, entity) = SagerDatabase.instance.runInTransaction(java.util.concurrent.Callable {
        val group = if (groupId == 0L) {
            require(title.isNotBlank() && groups.allGroups().none { it.displayName() == title })
            ProxyGroup(name = title, userOrder = groups.nextOrder() ?: 1L).also { it.id = groups.createGroup(it) }
        } else checkNotNull(groups.getById(groupId)).also { require(it.type == GroupType.BASIC) }
        val profile = ProxyEntity(groupId = group.id).apply {
            putBean(bean)
            userOrder = profiles.nextOrder(group.id) ?: 1L
        }
        profile.id = profiles.addProxy(profile)
        group to profile
    })
    if (groupId == 0L) GroupManager.iterator { groupAdd(group) }
    ProfileManager.iterator { onAdd(entity) }
    return group
}
