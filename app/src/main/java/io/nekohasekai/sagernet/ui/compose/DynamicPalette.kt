@file:Suppress("RestrictedApi")

package io.nekohasekai.sagernet.ui.compose

import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.google.android.material.color.utilities.*
import io.nekohasekai.sagernet.R

// Keep Material Components' library-scoped scheme APIs isolated in this adapter.
internal enum class PaletteStyle(@StringRes val title: Int) {
    SYSTEM(R.string.palette_system),
    TONAL_SPOT(R.string.palette_tonal_spot),
    VIBRANT(R.string.palette_vibrant),
    EXPRESSIVE(R.string.palette_expressive),
    NEUTRAL(R.string.palette_neutral),
    MONOCHROME(R.string.palette_monochrome),
    FIDELITY(R.string.palette_fidelity),
    CONTENT(R.string.palette_content),
    RAINBOW(R.string.palette_rainbow),
    FRUIT_SALAD(R.string.palette_fruit_salad);

    companion object {
        fun from(value: String) = entries.firstOrNull { it.name == value } ?: SYSTEM
    }
}

@RequiresApi(Build.VERSION_CODES.S)
@Composable
internal fun dynamicPalette(style: PaletteStyle): ColorScheme {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val configuration = LocalConfiguration.current
    val seed = context.getColor(android.R.color.system_accent1_500)
    return remember(context, configuration, seed, dark, style) {
        dynamicPalette(context, style, dark)
    }
}

@RequiresApi(Build.VERSION_CODES.S)
internal fun dynamicPalette(context: Context, style: PaletteStyle, dark: Boolean): ColorScheme =
    if (style == PaletteStyle.SYSTEM) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        generatedPalette(style, context.getColor(android.R.color.system_accent1_500), dark)
    }

internal fun generatedPalette(style: PaletteStyle, seed: Int, dark: Boolean): ColorScheme {
    val source = Hct.fromInt(seed)
    val scheme = when (style) {
        PaletteStyle.SYSTEM -> error("The system palette comes directly from Android")
        PaletteStyle.TONAL_SPOT -> SchemeTonalSpot(source, dark, 0.0)
        PaletteStyle.VIBRANT -> SchemeVibrant(source, dark, 0.0)
        PaletteStyle.EXPRESSIVE -> SchemeExpressive(source, dark, 0.0)
        PaletteStyle.NEUTRAL -> SchemeNeutral(source, dark, 0.0)
        PaletteStyle.MONOCHROME -> SchemeMonochrome(source, dark, 0.0)
        PaletteStyle.FIDELITY -> SchemeFidelity(source, dark, 0.0)
        PaletteStyle.CONTENT -> SchemeContent(source, dark, 0.0)
        PaletteStyle.RAINBOW -> SchemeRainbow(source, dark, 0.0)
        PaletteStyle.FRUIT_SALAD -> SchemeFruitSalad(source, dark, 0.0)
    }
    return (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = Color(scheme.primary),
        onPrimary = Color(scheme.onPrimary),
        primaryContainer = Color(scheme.primaryContainer),
        onPrimaryContainer = Color(scheme.onPrimaryContainer),
        inversePrimary = Color(scheme.inversePrimary),
        secondary = Color(scheme.secondary),
        onSecondary = Color(scheme.onSecondary),
        secondaryContainer = Color(scheme.secondaryContainer),
        onSecondaryContainer = Color(scheme.onSecondaryContainer),
        tertiary = Color(scheme.tertiary),
        onTertiary = Color(scheme.onTertiary),
        tertiaryContainer = Color(scheme.tertiaryContainer),
        onTertiaryContainer = Color(scheme.onTertiaryContainer),
        background = Color(scheme.background),
        onBackground = Color(scheme.onBackground),
        surface = Color(scheme.surface),
        onSurface = Color(scheme.onSurface),
        surfaceVariant = Color(scheme.surfaceVariant),
        onSurfaceVariant = Color(scheme.onSurfaceVariant),
        surfaceTint = Color(scheme.surfaceTint),
        inverseSurface = Color(scheme.inverseSurface),
        inverseOnSurface = Color(scheme.inverseOnSurface),
        error = Color(scheme.error),
        onError = Color(scheme.onError),
        errorContainer = Color(scheme.errorContainer),
        onErrorContainer = Color(scheme.onErrorContainer),
        outline = Color(scheme.outline),
        outlineVariant = Color(scheme.outlineVariant),
        scrim = Color(scheme.scrim),
        surfaceBright = Color(scheme.surfaceBright),
        surfaceDim = Color(scheme.surfaceDim),
        surfaceContainer = Color(scheme.surfaceContainer),
        surfaceContainerHigh = Color(scheme.surfaceContainerHigh),
        surfaceContainerHighest = Color(scheme.surfaceContainerHighest),
        surfaceContainerLow = Color(scheme.surfaceContainerLow),
        surfaceContainerLowest = Color(scheme.surfaceContainerLowest)
    )
}
