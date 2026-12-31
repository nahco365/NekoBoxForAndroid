package io.nekohasekai.sagernet.ui.compose

import android.content.Context
import android.os.Build
import android.view.ContextThemeWrapper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.utils.Theme
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import com.google.android.material.color.MaterialColors
import com.google.android.material.R as MaterialR

internal val LocalDynamicColors = staticCompositionLocalOf { false }

internal data class ThemePreview(val manual: Int, val dynamic: Boolean, val style: PaletteStyle)

internal val LocalThemePreview = staticCompositionLocalOf<MutableState<ThemePreview?>> {
    error("Theme preview requires NekoTheme")
}

@Composable
fun NekoTheme(content: @Composable () -> Unit) {
    val view = LocalView.current
    val preview = remember(view) { mutableStateOf<ThemePreview?>(null) }
    val draft = preview.value
    val savedDynamic = remember(view) { Theme.dynamicColorsEnabled }
    val dynamic = draft?.dynamic ?: savedDynamic
    val colors = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && dynamic) {
        val style = draft?.style ?: remember(view) { PaletteStyle.from(DataStore.dynamicPalette) }
        dynamicPalette(style)
    } else {
        val context = remember(view, draft?.manual) {
            if (draft == null) view.context
            else ContextThemeWrapper(view.context, Theme.getTheme(draft.manual))
        }
        manualPalette(context)
    }
    // Keep the same composition when switching between manual and dynamic colors.
    CompositionLocalProvider(LocalDynamicColors provides dynamic, LocalThemePreview provides preview) {
        MaterialTheme(colorScheme = colors, content = content)
    }
}

internal fun manualPalette(context: Context): androidx.compose.material3.ColorScheme {
    val primary = MaterialColors.getColor(context, androidx.appcompat.R.attr.colorPrimary, "NekoTheme")
    val surface = MaterialColors.getColor(context, MaterialR.attr.colorSurface, "NekoTheme")
    val defaults = if (MaterialColors.isColorLight(surface)) lightColorScheme() else darkColorScheme()
    return defaults.copy(
        primary = Color(primary),
        onPrimary = if (MaterialColors.isColorLight(primary)) Color.Black else Color.White,
        primaryContainer = Color(primary).copy(alpha = 0.22f).compositeOver(Color(surface)),
        onPrimaryContainer = defaults.onSurface,
        surfaceContainerLow = defaults.onSurface.copy(alpha = 0.05f).compositeOver(Color(surface)),
        surface = Color(surface),
        background = Color(surface)
    )
}
