package io.nekohasekai.sagernet.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.integerArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ui.compose.PaletteStyle
import io.nekohasekai.sagernet.ui.compose.LocalThemePreview
import io.nekohasekai.sagernet.ui.compose.ThemePreview
import io.nekohasekai.sagernet.ui.compose.dynamicPalette

@Composable
internal fun ThemeDialog(
    initialManual: Int, initialDynamic: Boolean, initialStyle: PaletteStyle,
    dismiss: () -> Unit, applyTheme: (Int, Boolean, PaletteStyle) -> Unit
) {
    var manual by rememberSaveable { mutableIntStateOf(initialManual) }
    var dynamic by rememberSaveable { mutableStateOf(initialDynamic) }
    var selected by rememberSaveable { mutableStateOf(initialStyle) }
    val supported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val preview = LocalThemePreview.current
    val draft = ThemePreview(manual, dynamic, selected)
    SideEffect { preview.value = draft }
    DisposableEffect(preview) {
        onDispose { preview.value = null }
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.theme)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .toggleable(dynamic, enabled = supported, role = Role.Switch) { dynamic = it },
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.dynamic_colors), Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmall)
                    Switch(checked = dynamic, onCheckedChange = null, enabled = supported)
                }
                if (!supported) Text(stringResource(R.string.dynamic_colors_unsupported),
                    style = MaterialTheme.typography.bodySmall)
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && dynamic) {
                    Column(Modifier.selectableGroup()) {
                        for (style in PaletteStyle.entries) {
                            val colors = dynamicPalette(style)
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .selectable(selected == style, role = Role.RadioButton) { selected = style },
                                verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = selected == style, onClick = null)
                                Text(stringResource(style.title), Modifier.weight(1f).padding(horizontal = 10.dp))
                                for (swatch in listOf(colors.primary, colors.secondary, colors.tertiary)) {
                                    Box(Modifier.padding(start = 3.dp).size(19.dp).background(swatch, CircleShape))
                                }
                            }
                        }
                    }
                } else {
                    val colors = integerArrayResource(R.array.material_colors)
                    Column(Modifier.fillMaxWidth().selectableGroup(), horizontalAlignment = Alignment.CenterHorizontally) {
                        colors.toList().chunked(4).forEachIndexed { group, palette ->
                            Row {
                                palette.forEachIndexed { index, color ->
                                    val id = group * 4 + index + 1
                                    Box(Modifier.size(52.dp).selectable(id == manual, role = Role.RadioButton) {
                                        manual = id
                                    }.semantics { contentDescription = "#%06X".format(color and 0xffffff) },
                                        contentAlignment = Alignment.Center) {
                                        Box(Modifier.size(38.dp).background(Color(color), CircleShape))
                                        if (id == manual) Box(Modifier.size(12.dp).background(Color.White, CircleShape))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { applyTheme(manual, dynamic, selected) }) { Text(stringResource(R.string.apply)) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(android.R.string.cancel)) } }
    )
}
