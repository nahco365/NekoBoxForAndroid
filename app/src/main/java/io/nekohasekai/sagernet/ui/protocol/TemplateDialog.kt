package io.nekohasekai.sagernet.ui.protocol

import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.DialogFragment
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ui.compose.NekoTheme
import io.nekohasekai.sagernet.ui.protocol.OutboundTemplate.Kind

class TemplateDialog : DialogFragment() {
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?) =
        ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            val json = DataStore.serverConfig
            val template = OutboundTemplate.typeOf(json)?.let { ProtocolEditors.templates[it] }
            val initial = runCatching { template?.values(json) }.getOrNull()
            setContent {
                NekoTheme {
                    Surface {
                        if (template == null || initial == null) {
                            Text(stringResource(R.string.error_title), Modifier.padding(24.dp))
                        } else {
                            OutboundFields(template, initial, onCancel = { dismiss() }) { values ->
                                DataStore.serverConfig = template.apply(json, values)
                                DataStore.dirty = true
                                parentFragmentManager.setFragmentResult("templateApplied", Bundle())
                                dismiss()
                            }
                        }
                    }
                }
            }
        }
}

@Composable
internal fun OutboundFields(
    template: OutboundTemplate, initial: Map<String, String>,
    onCancel: (() -> Unit)?, onApply: (Map<String, String>) -> Unit
) {
    val values = remember(template) { mutableStateMapOf<String, String>().apply { putAll(initial) } }
    fun update(path: String, value: String) {
        values[path] = value
        if (onCancel == null) onApply(values.toMap())
    }
    Column(Modifier.fillMaxWidth().padding(if (onCancel == null) 0.dp else 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (onCancel != null) Text(template.title, style = MaterialTheme.typography.titleLarge)
        Column(if (onCancel == null) Modifier else Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (field in template.fields) {
                if (!field.visible(values)) continue
                val value = values.getValue(field.path)
                val label = field.label + if (field.required) " *" else ""
                if (field.choices.isNotEmpty()) {
                    var expanded by remember(field.path) { mutableStateOf(false) }
                    Box(Modifier.fillMaxWidth()) {
                        OutlinedTextField(value, {}, Modifier.fillMaxWidth(), readOnly = true,
                            label = { Text(label) }, trailingIcon = { Text("▾") })
                        Spacer(Modifier.matchParentSize().clickable { expanded = true })
                        DropdownMenu(expanded, { expanded = false }) {
                            for (choice in (if (field.required) emptyList() else listOf("")) + field.choices) {
                                DropdownMenuItem(text = { Text(choice.ifEmpty { "—" }) }, onClick = {
                                    update(field.path, choice)
                                    expanded = false
                                })
                            }
                        }
                    }
                } else if (field.kind == Kind.BOOLEAN) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(field.label, Modifier.weight(1f))
                        Switch(value.toBoolean(), { update(field.path, it.toString()) })
                    }
                } else {
                    val multiline = field.kind == Kind.PEM || field.kind == Kind.PRIVATE
                    OutlinedTextField(value, { update(field.path, it) }, Modifier.fillMaxWidth(),
                        label = { Text(label) }, singleLine = !multiline, maxLines = if (multiline) 6 else 1,
                        isError = value.isNotEmpty() && !field.valid(value),
                        visualTransformation = if (field.kind == Kind.SECRET || field.kind == Kind.PRIVATE) PasswordVisualTransformation()
                            else VisualTransformation.None,
                        keyboardOptions = KeyboardOptions(keyboardType = when (field.kind) {
                            Kind.SECRET, Kind.PRIVATE -> KeyboardType.Password
                            Kind.PORT, Kind.INTEGER -> KeyboardType.Number
                            else -> KeyboardType.Text
                        }))
                }
            }
        }
        if (onCancel != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onCancel) { Text(stringResource(android.R.string.cancel)) }
            Button(onClick = { onApply(values) },
                enabled = template.fields.all { !it.visible(values) || it.valid(values.getValue(it.path)) }) {
                Text(stringResource(R.string.apply))
            }
        }
    }
}
