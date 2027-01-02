package io.nekohasekai.sagernet.ui

import android.Manifest
import android.app.Activity
import android.app.TimePickerDialog
import android.content.*
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.automation.*
import io.nekohasekai.sagernet.automation.Action
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.ui.compose.RowDrag
import io.nekohasekai.sagernet.ui.compose.composePage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class AutomationActivity : ThemedActivity() {
    private var plan by mutableStateOf(Plan())
    private var nodes by mutableStateOf<Map<Long, String>>(emptyMap())
    private var history by mutableStateOf("")
    private var wifiAllowed by mutableStateOf(false)
    private var pending: Plan? = null
    private val permission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        wifiAllowed = canReadWifi()
        val next = pending ?: return@registerForActivityResult
        pending = null
        if (next.needsIdentity && !wifiAllowed) message(R.string.scene_hidden)
        prepare(next)
    }
    private val vpn = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val next = pending ?: return@registerForActivityResult
        pending = null
        if (it.resultCode == Activity.RESULT_OK) applyPlan(next) else message(R.string.scene_authorize)
    }
    private val updates = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { history = SceneStore.history() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.layout_compose_page)
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.apply {
            setTitle(R.string.scene_title)
            setDisplayHomeAsUpEnabled(true)
        }
        plan = SceneStore.read()
        lifecycleScope.launch {
            nodes = withContext(Dispatchers.IO) {
                val groups = SagerDatabase.groupDao.allGroups().associate { it.id to it.displayName() }
                SagerDatabase.proxyDao.getAll().associate { node ->
                    node.id to listOfNotNull(groups[node.groupId], node.displayName()).joinToString(" · ")
                }
            }
        }
        window.decorView.composePage {
            SceneList(plan, nodes, history, wifiAllowed, ::submit, ::requestWifi)
        }
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(this, updates, IntentFilter(UPDATED), ContextCompat.RECEIVER_NOT_EXPORTED)
        history = SceneStore.history()
    }

    override fun onResume() {
        super.onResume()
        wifiAllowed = canReadWifi()
    }

    override fun onStop() {
        unregisterReceiver(updates)
        super.onStop()
    }

    private fun message(id: Int) = Toast.makeText(this, id, Toast.LENGTH_LONG).show()

    private fun requestWifi() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        } else permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
    }

    private fun submit(updated: Plan) {
        val next = if (updated.rules.none { it.enabled }) updated.copy(mode = Mode.OFF) else updated
        if (next.mode == Mode.OFF) {
            applyPlan(next)
            return
        }
        val ask = mutableListOf<String>()
        if (next.needsIdentity && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            ask += Manifest.permission.ACCESS_COARSE_LOCATION
            ask += Manifest.permission.ACCESS_FINE_LOCATION
        }
        if (next.mode == Mode.ALWAYS && Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ask += Manifest.permission.POST_NOTIFICATIONS
        }
        if (ask.isEmpty()) prepare(next) else {
            pending = next
            permission.launch(ask.toTypedArray())
        }
    }

    private fun prepare(next: Plan) {
        if (DataStore.serviceMode == Key.MODE_VPN && next.rules.any { it.enabled && it.action != Action.DISCONNECT }) {
            val request = VpnService.prepare(this)
            if (request != null) {
                pending = next
                vpn.launch(request)
                return
            }
        }
        applyPlan(next)
    }

    private fun applyPlan(next: Plan) {
        if (!AutomationService.configure(this, next)) {
            message(R.string.scene_restricted)
            AutomationService.configure(this, next.copy(mode = Mode.OFF))
        }
        plan = SceneStore.read()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }
    override fun snackbarInternal(text: CharSequence): Snackbar =
        Snackbar.make(findViewById(R.id.page_content), text, Snackbar.LENGTH_LONG)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(selected: Int, labels: List<Int>, enabled: Boolean = true, select: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { i, id ->
            FilterChip(selected = selected == i, enabled = enabled || i == 0, onClick = { select(i) },
                label = { Text(stringResource(id)) })
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun SwitchRow(title: Int, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(title), Modifier.weight(1f))
        Switch(checked, change)
    }
}

@Composable
private fun SceneList(plan: Plan, nodes: Map<Long, String>, history: String, wifiAllowed: Boolean,
                      save: (Plan) -> Unit, authorize: () -> Unit) {
    val list = rememberLazyListState()
    val drag = remember(list) { RowDrag(list) }
    var rows by remember(plan) { mutableStateOf(plan.rules) }
    var editing by remember { mutableStateOf<Rule?>(null) }
    var deleting by remember { mutableStateOf<Rule?>(null) }
    var log by rememberSaveable { mutableStateOf(false) }
    val hasRules = plan.rules.any { it.enabled }
    fun replace(rule: Rule) {
        val updated = if (plan.rules.none { it.id == rule.id }) plan.rules + rule
            else plan.rules.map { if (it.id == rule.id) rule else it }
        save(plan.copy(rules = updated))
    }

    fun move(from: Int, to: Int): Boolean {
        if (from == to || from !in rows.indices || to !in rows.indices) return false
        rows = rows.toMutableList().apply { add(to, removeAt(from)) }
        return true
    }
    // The gesture survives plan changes. A local function reference compares equal
    // across recompositions and can leave rememberUpdatedState holding an old plan.
    val commitOrder: () -> Unit = {
        // A long press without a move must not restart the monitor or override a manual stop.
        if (rows != plan.rules) save(plan.copy(rules = rows))
    }
    LazyColumn(state = list, contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize().navigationBarsPadding()
    ) {
        item(key = "modes") {
            Text(stringResource(R.string.scene_mode), style = MaterialTheme.typography.titleMedium)
            Chips(plan.mode.ordinal, listOf(R.string.scene_off, R.string.scene_active, R.string.scene_always), hasRules) {
                save(plan.copy(mode = Mode.entries[it]))
            }
            Hint(stringResource(when (plan.mode) {
                Mode.OFF -> if (hasRules) R.string.scene_off_hint else R.string.scene_no_rules
                Mode.ACTIVE -> R.string.scene_active_hint
                Mode.ALWAYS -> R.string.scene_always_hint
            }))
            if (plan.mode == Mode.ALWAYS) {
                SwitchRow(R.string.scene_boot, plan.boot) { save(plan.copy(boot = it)) }
                Hint(stringResource(R.string.scene_boot_hint))
                TextButton(onClick = { save(plan) }) { Text(stringResource(R.string.scene_again)) }
            }
            if (plan.needsIdentity && !wifiAllowed) {
                Hint(stringResource(R.string.scene_hidden))
                TextButton(onClick = authorize) { Text(stringResource(R.string.scene_grant)) }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.scene_rules), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { log = true }) { Text(stringResource(R.string.scene_history)) }
            }
            Hint(stringResource(R.string.scene_priority))
            Spacer(Modifier.height(12.dp))
            Button(onClick = { editing = Rule() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.scene_add)) }
        }
        itemsIndexed(rows, key = { _, r -> r.id }) { index, rule ->
            // Handle long presses on the card before the scrollable parent consumes movement.
            val gesture = drag.gesture(rows.size > 1, { from, to -> move(from - 1, to - 1) },
                commitOrder, rowKey = rule.id) { rows.getOrNull(it - 1)?.id }
            Card(modifier = gesture.fillMaxWidth().then(drag.item(rule.id))) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text((index + 1).toString() + "  " + rule.name, Modifier.weight(1f),
                            style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Switch(rule.enabled, { replace(rule.copy(enabled = it)) })
                    }
                    val conditions = mutableListOf<String>()
                    if (rule.link == Link.WIFI) conditions += listOf("Wi-Fi", rule.ssid, rule.bssid).filter(String::isNotBlank).joinToString(" ")
                    if (rule.link == Link.MOBILE) conditions += stringResource(R.string.scene_mobile)
                    if (rule.hasTime) conditions += clock(rule.from) + " – " + clock(rule.until)
                    if (rule.charging != null) conditions += stringResource(if (rule.charging) R.string.scene_charging else R.string.scene_battery)
                    Hint(conditions.joinToString(if (rule.any) " / " else " + "))
                    Text("→ " + when (rule.action) {
                        Action.DISCONNECT -> stringResource(R.string.scene_disconnect)
                        Action.CURRENT -> stringResource(R.string.scene_current)
                        Action.NODE -> nodes[rule.node] ?: stringResource(R.string.scene_missing)
                    }, color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (rows.size > 1) {
                            IconButton(onClick = { if (move(index, index - 1)) commitOrder() },
                                enabled = index > 0 && drag.key == null) {
                                Icon(painterResource(R.drawable.baseline_arrow_back_24),
                                    stringResource(R.string.scene_up), Modifier.rotate(90f))
                            }
                            IconButton(onClick = { if (move(index, index + 1)) commitOrder() },
                                enabled = index < rows.lastIndex && drag.key == null) {
                                Icon(painterResource(R.drawable.baseline_arrow_back_24),
                                    stringResource(R.string.scene_down), Modifier.rotate(-90f))
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { deleting = rule }) { Text(stringResource(R.string.delete)) }
                        TextButton(onClick = { editing = rule }) { Text(stringResource(R.string.scene_edit)) }
                    }
                }
            }
        }
    }
    if (log) AlertDialog(onDismissRequest = { log = false }, title = { Text(stringResource(R.string.scene_history)) },
        text = { Text(history.ifBlank { stringResource(R.string.scene_empty) },
            Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) },
        confirmButton = { TextButton(onClick = { log = false }) { Text(stringResource(android.R.string.ok)) } })
    deleting?.let { rule ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text(stringResource(R.string.scene_remove)) },
            text = { Text(rule.name) },
            confirmButton = { TextButton(onClick = {
                save(plan.copy(rules = plan.rules.filterNot { it.id == rule.id }))
                deleting = null
            }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(android.R.string.cancel)) } })
    }
    editing?.let { initial ->
        RuleDialog(initial, nodes, wifiAllowed, authorize, { editing = null }) { replace(it); editing = null }
    }
}

private fun clock(minutes: Int): String = String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60)

@Composable
private fun RuleDialog(initial: Rule, nodes: Map<Long, String>, wifiAllowed: Boolean, authorize: () -> Unit,
                       cancel: () -> Unit, save: (Rule) -> Unit) {
    var rule by remember(initial) { mutableStateOf(initial) }
    var picker by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val missing = rule.action == Action.NODE && rule.node !in nodes
    fun time(start: Boolean) {
        val value = if (start) rule.from else rule.until
        TimePickerDialog(context, { _, hour, minute ->
            val change = hour * 60 + minute
            rule = if (start) rule.copy(from = change) else rule.copy(until = change)
        }, value / 60, value % 60, true).show()
    }
    AlertDialog(onDismissRequest = cancel,
        title = { Text(stringResource(if (initial.name.isBlank()) R.string.scene_add else R.string.scene_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(rule.name, { rule = rule.copy(name = it) }, singleLine = true,
                    label = { Text(stringResource(R.string.scene_name)) })
                SwitchRow(R.string.scene_enable, rule.enabled) { rule = rule.copy(enabled = it) }
                Text(stringResource(R.string.scene_when), style = MaterialTheme.typography.titleMedium)
                Chips(if (rule.any) 1 else 0, listOf(R.string.scene_all, R.string.scene_any)) {
                    rule = rule.copy(any = it == 1)
                }
                Hint(stringResource(R.string.scene_network))
                Chips(rule.link.ordinal, listOf(R.string.scene_unlimited, R.string.scene_wifi, R.string.scene_mobile)) {
                    rule = rule.copy(link = Link.entries[it])
                }
                if (rule.link == Link.WIFI) {
                    OutlinedTextField(rule.ssid, { rule = rule.copy(ssid = it) }, singleLine = true,
                        label = { Text(stringResource(R.string.scene_ssid)) })
                    OutlinedTextField(rule.bssid, { rule = rule.copy(bssid = it.trim()) }, singleLine = true,
                        label = { Text(stringResource(R.string.scene_bssid)) })
                    Hint(stringResource(R.string.scene_identity))
                    if (rule.needsIdentity && !wifiAllowed) {
                        TextButton(onClick = authorize) { Text(stringResource(R.string.scene_grant)) }
                    }
                }
                SwitchRow(R.string.scene_time, rule.hasTime) {
                    rule = rule.copy(from = if (it) 480 else -1, until = if (it) 1080 else -1)
                }
                if (rule.hasTime) {
                    Row {
                        OutlinedButton(onClick = { time(true) }) { Text(clock(rule.from)) }
                        Spacer(Modifier.width(12.dp))
                        OutlinedButton(onClick = { time(false) }) { Text(clock(rule.until)) }
                    }
                    Hint(stringResource(R.string.scene_timing))
                }
                Hint(stringResource(R.string.scene_power))
                Chips(when (rule.charging) { null -> 0; true -> 1; false -> 2 },
                    listOf(R.string.scene_either, R.string.scene_charging, R.string.scene_battery)) {
                    rule = rule.copy(charging = if (it == 0) null else it == 1)
                }
                Text(stringResource(R.string.scene_then), style = MaterialTheme.typography.titleMedium)
                Chips(rule.action.ordinal, listOf(R.string.scene_disconnect, R.string.scene_current, R.string.scene_node)) {
                    rule = rule.copy(action = Action.entries[it])
                }
                if (rule.action == Action.NODE) {
                    OutlinedButton(onClick = { picker = true }) {
                        Text(nodes[rule.node] ?: stringResource(R.string.scene_pick))
                    }
                    if (missing && rule.node > 0) Hint(stringResource(R.string.scene_invalid_node))
                }
                if (!rule.valid && rule.name.isNotBlank()) Hint(stringResource(R.string.scene_invalid))
            }
        },
        confirmButton = { TextButton(enabled = rule.valid && !missing, onClick = {
            save(rule.copy(name = rule.name.trim(), ssid = if (rule.link == Link.WIFI) rule.ssid else "",
                bssid = if (rule.link == Link.WIFI) rule.bssid else ""))
        }) { Text(stringResource(R.string.scene_save)) } },
        dismissButton = { TextButton(onClick = cancel) { Text(stringResource(android.R.string.cancel)) } }
    )
    if (picker) {
        var query by remember { mutableStateOf("") }
        val filtered = remember(query, nodes) { nodes.entries.filter { it.value.contains(query, ignoreCase = true) } }
        AlertDialog(onDismissRequest = { picker = false }, title = { Text(stringResource(R.string.scene_pick)) },
            text = {
                Column {
                    OutlinedTextField(query, { query = it }, singleLine = true,
                        label = { Text(stringResource(R.string.scene_search)) })
                    if (filtered.isEmpty()) Hint(stringResource(R.string.scene_none))
                    LazyColumn(Modifier.heightIn(max = 340.dp)) {
                        items(filtered, key = { it.key }) { (id, label) ->
                            Text(label, Modifier.fillMaxWidth().clickable {
                                rule = rule.copy(node = id)
                                picker = false
                            }.padding(vertical = 14.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picker = false }) { Text(stringResource(android.R.string.cancel)) } })
    }
}
