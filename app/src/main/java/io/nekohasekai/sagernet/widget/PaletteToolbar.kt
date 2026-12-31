package io.nekohasekai.sagernet.widget

import android.content.Context
import android.content.ContextWrapper
import android.content.res.ColorStateList
import android.util.AttributeSet
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.R as AppCompatR
import androidx.appcompat.widget.SearchView
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.doOnPreDraw
import com.google.android.material.appbar.MaterialToolbar
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ui.ThemedActivity

/** XML toolbars share the Activity's resolved Material 3 palette with Compose. */
class PaletteToolbar(context: Context, attrs: AttributeSet?) : MaterialToolbar(context, attrs) {
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<ThemedActivity>().firstOrNull() ?: return
        val scheme = activity.windowPalette
        val primary = scheme.primary.toArgb()
        val tint = scheme.onPrimary.toArgb()
        (parent as? View)?.setBackgroundColor(primary)
        setBackgroundColor(primary)
        setTitleTextColor(tint)
        setSubtitleTextColor(tint)
        setNavigationIconTint(tint)
        doOnPreDraw {
            overflowIcon?.mutate()?.setTint(tint)
            for (index in 0 until menu.size()) {
                menu.getItem(index).icon?.mutate()?.setTint(tint)
            }
            // AppCompat draws its own search button instead of MenuItem.icon.
            findViewById<SearchView>(R.id.action_search)?.let { search ->
                val foreground = ColorStateList.valueOf(tint)
                for (id in intArrayOf(AppCompatR.id.search_button, AppCompatR.id.search_close_btn,
                    AppCompatR.id.search_mag_icon, AppCompatR.id.search_go_btn, AppCompatR.id.search_voice_btn)) {
                    search.findViewById<ImageView>(id)?.imageTintList = foreground
                }
                search.findViewById<TextView>(AppCompatR.id.search_src_text)?.apply {
                    setTextColor(tint)
                    setHintTextColor(tint)
                }
            }
        }
    }
}
