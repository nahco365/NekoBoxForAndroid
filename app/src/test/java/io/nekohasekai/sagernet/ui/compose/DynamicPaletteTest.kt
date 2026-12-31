package io.nekohasekai.sagernet.ui.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class DynamicPaletteTest {
    @Test fun unknownStyleFallsBackToSystem() {
        assertEquals(PaletteStyle.SYSTEM, PaletteStyle.from("unknown"))
        for (style in PaletteStyle.entries) assertEquals(style, PaletteStyle.from(style.name))
    }

    @Test fun allGeneratedPalettesSupportDayAndNight() {
        for (style in PaletteStyle.entries.filterNot { it == PaletteStyle.SYSTEM }) {
            val light = generatedPalette(style, 0xff4878bc.toInt(), false)
            val dark = generatedPalette(style, 0xff4878bc.toInt(), true)
            assertNotEquals(light.surface, dark.surface)
            for (colors in listOf(light, dark)) {
                assertNotEquals(colors.primary, colors.onPrimary)
                assertNotEquals(colors.surfaceContainerHighest, colors.onSurface)
            }
        }
    }
}
