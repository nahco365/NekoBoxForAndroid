package io.nekohasekai.sagernet.ui.compose

import androidx.compose.ui.graphics.compositeOver
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import com.google.android.material.color.MaterialColors
import com.google.android.material.R as MaterialR

@Composable
fun NekoTheme(content: @Composable () -> Unit) {
    val view = LocalView.current
    val primary = MaterialColors.getColor(view, androidx.appcompat.R.attr.colorPrimary)
    val surface = MaterialColors.getColor(view, MaterialR.attr.colorSurface)
    val defaults = if (MaterialColors.isColorLight(surface)) lightColorScheme() else darkColorScheme()
    MaterialTheme(
        colorScheme = defaults.copy(
            primary = Color(primary),
            onPrimary = if (MaterialColors.isColorLight(primary)) Color.Black else Color.White,
            primaryContainer = Color(primary).copy(alpha = 0.22f).compositeOver(Color(surface)),
            onPrimaryContainer = defaults.onSurface,
            surfaceContainerLow = defaults.onSurface.copy(alpha = 0.05f).compositeOver(Color(surface)),
            surface = Color(surface),
            background = Color(surface)
        ),
        content = content
    )
}
