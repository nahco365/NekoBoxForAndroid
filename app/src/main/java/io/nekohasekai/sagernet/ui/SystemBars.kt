package io.nekohasekai.sagernet.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.View
import android.view.Window
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding

/** One inset owner for Compose routes, fragment toolbars and standalone editors. */
internal class SystemBars(private val window: Window) {
    private val content = requireNotNull(window.findViewById<View>(android.R.id.content))
    private val controller = WindowCompat.getInsetsController(window, window.decorView)
    private val statusPaint = Paint()
    private val backdrop = object : ColorDrawable() {
        override fun draw(canvas: Canvas) {
            super.draw(canvas)
            canvas.drawRect(0f, 0f, bounds.width().toFloat(), content.paddingTop.toFloat(), statusPaint)
        }
    }

    @Suppress("DEPRECATION")
    private fun configureWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT < 35) {
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
        }
        if (Build.VERSION.SDK_INT >= 28) window.navigationBarDividerColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
    }

    init {
        configureWindow()
        content.background = backdrop
        ViewCompat.setOnApplyWindowInsetsListener(content) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.updatePadding(safe.left, safe.top, safe.right, safe.bottom)
            // Children still receive the remaining keyboard area, without a second bar offset.
            insets.inset(safe.left, safe.top, safe.right, safe.bottom)
        }
        ViewCompat.requestApplyInsets(content)
    }

    fun update(status: Int, navigation: Int) {
        val bottom = if (Build.VERSION.SDK_INT < 26 && light(navigation)) {
            // Android 6–7 can only draw white navigation buttons.
            ColorUtils.blendARGB(navigation, Color.BLACK, 0.55f)
        } else navigation
        if (statusPaint.color == status && backdrop.color == bottom) return
        statusPaint.color = status
        backdrop.color = bottom
        backdrop.invalidateSelf()
        controller.isAppearanceLightStatusBars = light(status)
        if (Build.VERSION.SDK_INT >= 26) controller.isAppearanceLightNavigationBars = light(bottom)
    }

    private fun light(color: Int) = ColorUtils.calculateLuminance(color) > 0.179
}
