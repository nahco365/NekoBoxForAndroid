package io.nekohasekai.sagernet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.integerArrayResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R

private val logBufferSetting = GlobalSetting(Key.LOG_BUF_SIZE, R.string.log_buffer_kb, SettingKind.Text)

@Composable
internal fun SettingsScreen(
    state: SettingsState?,
    change: (GlobalSetting, String, Int?) -> Unit,
    editConfig: () -> Unit
) {
    var dialogKey by rememberSaveable { mutableStateOf<String?>(null) }
    var customMtu by rememberSaveable { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize()) {
        if (state == null) {
            Box(contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Surface
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 112.dp)) {
            settingsSections.forEach { (title, rows) ->
                item(key = title) {
                    Text(stringResource(title), Modifier.padding(start = 20.dp, top = 20.dp, bottom = 6.dp),
                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
                }
                items(rows, key = { it.key }) { row ->
                    val value = state.values.getValue(row.key)
                    val enabled = row.key != Key.PROFILE_TRAFFIC_STATISTICS ||
                        state.values[Key.SPEED_INTERVAL] != "0"
                    SettingRow(row, value, enabled, onClick = {
                        when (row.kind) {
                            SettingKind.Toggle -> change(row, (!value.toBoolean()).toString(), null)
                            SettingKind.Config -> editConfig()
                            else -> {
                                customMtu = false
                                dialogKey = row.key
                            }
                        }
                    }, onLongClick = when (row.key) {
                        Key.LOG_LEVEL -> ({ dialogKey = Key.LOG_BUF_SIZE })
                        Key.MTU -> ({
                            customMtu = true
                            dialogKey = row.key
                        })
                        else -> null
                    })
                }
            }
        }
        val key = dialogKey ?: return@Surface
        val row = if (key == Key.LOG_BUF_SIZE) logBufferSetting else
            settingsSections.firstNotNullOf { (_, rows) -> rows.find { it.key == key } }
        val value = if (key == Key.LOG_BUF_SIZE) state.logBuffer.toString() else state.values.getValue(key)
        val dismiss = { dialogKey = null }
        val save = { text: String, count: Int? ->
            dismiss()
            change(row, text, count)
        }
        when {
            row.kind == SettingKind.Text || (key == Key.MTU && customMtu) ->
                TextSettingDialog(row, value, state.concurrency, dismiss, save)
            else -> ChoiceDialog(row, value, dismiss) { save(it, null) }
        }
    }
}

@Composable
private fun SettingRow(
    row: GlobalSetting, value: String, enabled: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)?
) {
    val summary = when {
        row.summary != 0 -> stringResource(row.summary)
        row.kind == SettingKind.Choice -> {
            val index = stringArrayResource(row.values).indexOf(value)
            stringArrayResource(row.entries).getOrNull(index) ?: value
        }
        row.kind == SettingKind.Config && value.isNotBlank() -> stringResource(R.string.lines, value.lines().size)
        row.kind == SettingKind.Text || row.kind == SettingKind.Config ->
            value.ifBlank { stringResource(androidx.preference.R.string.not_set) }
        else -> null
    }
    val toggle = row.kind == SettingKind.Toggle
    val input = if (toggle) Modifier.toggleable(value.toBoolean(), enabled, Role.Switch) { onClick() }
        else Modifier.combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
    Row(
        input.fillMaxWidth().heightIn(min = if (summary == null) 56.dp else 72.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp).alpha(if (enabled) 1f else 0.45f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (row.icon == 0) Spacer(Modifier.width(24.dp))
        else Icon(painterResource(row.icon), null, Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(stringResource(row.title), style = MaterialTheme.typography.bodyLarge)
            if (summary != null) Text(summary, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (toggle) Switch(checked = value.toBoolean(), enabled = enabled, onCheckedChange = null)
        if (row.kind == SettingKind.Theme) {
            Box(Modifier.size(32.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
        }
    }
}

@Composable
private fun ChoiceDialog(row: GlobalSetting, value: String, dismiss: () -> Unit, save: (String) -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(row.title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (row.kind == SettingKind.Theme) {
                    val colors = integerArrayResource(R.array.material_colors)
                    colors.toList().chunked(4).forEachIndexed { group, palette ->
                        Row {
                            palette.forEachIndexed { index, color ->
                                val id = (group * 4 + index + 1).toString()
                                Box(Modifier.size(52.dp).selectable(id == value, role = Role.RadioButton) { save(id) }
                                    .semantics { contentDescription = "#%06X".format(color and 0xffffff) },
                                    contentAlignment = Alignment.Center) {
                                    Box(Modifier.size(38.dp).background(Color(color), CircleShape))
                                    if (id == value) Box(Modifier.size(12.dp).background(Color.White, CircleShape))
                                }
                            }
                        }
                    }
                } else {
                    if (row.key == Key.LOG_LEVEL) Text(stringResource(R.string.log_level_help))
                    if (row.key == Key.MTU) Text(stringResource(R.string.mtu_help))
                    val values = stringArrayResource(row.values)
                    stringArrayResource(row.entries).zip(values).forEach { (label, option) ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(option == value, role = Role.RadioButton) { save(option) },
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = option == value, onClick = null)
                            Text(label, Modifier.padding(start = 12.dp))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(android.R.string.cancel)) } }
    )
}

@Composable
private fun TextSettingDialog(
    row: GlobalSetting, value: String, concurrency: Int,
    dismiss: () -> Unit, save: (String, Int?) -> Unit
) {
    var text by rememberSaveable(row.key) { mutableStateOf(value) }
    var count by rememberSaveable { mutableStateOf(concurrency.toString()) }
    val test = row.key == Key.CONNECTION_TEST_URL
    val range = when (row.key) {
        Key.MIXED_PORT -> 1..65535
        Key.MTU -> 1000..10000
        Key.LOG_BUF_SIZE -> 1..Int.MAX_VALUE
        else -> null
    }
    val valid = range == null || text.toIntOrNull()?.let { it in range } == true
    val validCount = !test || (count.toIntOrNull() ?: 0) > 0
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(row.title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = range != null,
                    isError = !valid,
                    supportingText = if (!valid) ({ Text(range.toString()) }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType =
                        if (range != null) KeyboardType.Number else KeyboardType.Uri)
                )
                if (test) OutlinedTextField(
                    value = count, onValueChange = { count = it },
                    label = { Text(stringResource(R.string.test_concurrency)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = !validCount, singleLine = true
                )
            }
        },
        confirmButton = {
            TextButton(enabled = valid && validCount,
                onClick = { save(text, if (test) count.toInt() else null) }) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(android.R.string.cancel)) } }
    )
}
