package com.shamia.assistant

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.shamia.assistant.ui.theme.ShamiaDarkPalette
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.max
import kotlin.math.min

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ThemeContrastTest {

    private fun contrastRatio(fg: Color, bg: Color): Double {
        val l1 = fg.luminance().toDouble()
        val l2 = bg.luminance().toDouble()
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    @Test
    fun darkPaletteBodyTextMeetsWcagAA() {
        val p = ShamiaDarkPalette
        val surfaces = listOf(p.background, p.surface, p.surfaceElevated, p.surfaceVariant)
        surfaces.forEach { bg ->
            val primaryRatio = contrastRatio(p.onSurface, bg)
            val mutedRatio = contrastRatio(p.onSurfaceMuted, bg)
            assertTrue("onSurface contrast $primaryRatio < 4.5 on $bg", primaryRatio >= 4.5)
            assertTrue("onSurfaceMuted contrast $mutedRatio < 4.5 on $bg", mutedRatio >= 4.5)
        }
    }

    @Test
    fun darkPaletteSemanticAccentsMeetWcagAALargeOrLabels() {
        val p = ShamiaDarkPalette
        val surfaces = listOf(p.background, p.surface, p.surfaceElevated)
        val accents = mapOf(
            "primary" to p.primary,
            "primaryBright" to p.primaryBright,
            "secondary" to p.secondary,
            "tertiary" to p.tertiary,
            "success" to p.success,
            "warning" to p.warning,
            "error" to p.error
        )
        surfaces.forEach { bg ->
            accents.forEach { (name, fg) ->
                val ratio = contrastRatio(fg, bg)
                assertTrue("$name contrast $ratio < 3.0 on $bg", ratio >= 3.0)
            }
        }
    }
}
