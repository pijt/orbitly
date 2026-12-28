package app.orbitly

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import kotlin.math.pow
import kotlin.math.roundToInt

/** Reine Farbrechnung (ARGB als Long), damit die Akzentfarbe hell wie dunkel lesbar bleibt. */
object FloatThemeLogic {
    const val WHITE = 0xFFFFFFFFL
    const val BLACK = 0xFF000000L

    /** Hintergrundfarben des Material-Schemas, gegen die der Akzent als Text steht. */
    const val LIGHT_SURFACE = 0xFFFEF7FFL
    const val DARK_SURFACE = 0xFF141218L

    /** Mindestkontrast für normalen Text (WCAG AA). */
    const val MIN_CONTRAST = 4.5

    private fun channel(argb: Long, shift: Int): Int = ((argb shr shift) and 0xFF).toInt()

    private fun luminance(argb: Long): Double {
        fun lin(c: Int): Double {
            val v = c / 255.0
            return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * lin(channel(argb, 16)) + 0.7152 * lin(channel(argb, 8)) + 0.0722 * lin(channel(argb, 0))
    }

    fun contrast(a: Long, b: Long): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private fun mix(a: Long, b: Long, t: Double): Long {
        fun c(shift: Int): Long = (channel(a, shift) + (channel(b, shift) - channel(a, shift)) * t).roundToInt().toLong() shl shift
        return BLACK or c(16) or c(8) or c(0)
    }

    /** Akzentfarbe, bei Bedarf schrittweise heller (dunkles Design) oder dunkler (helles Design). */
    fun readableAccent(argb: Long, dark: Boolean): Long {
        val surface = if (dark) DARK_SURFACE else LIGHT_SURFACE
        val target = if (dark) WHITE else BLACK
        return (0..20).map { mix(argb, target, it / 20.0) }.first { contrast(it, surface) >= MIN_CONTRAST }
    }

    /** Schriftfarbe auf der Akzentfläche: Weiß oder Schwarz, je nachdem, was besser lesbar ist. */
    fun onAccent(accent: Long): Long = if (contrast(accent, WHITE) >= contrast(accent, BLACK)) WHITE else BLACK
}

@Composable
fun FloatTheme(content: @Composable () -> Unit) {
    val dark = when (AppSettings.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val argb = FloatThemeLogic.readableAccent(argb = AppSettings.accent.argb, dark = dark)
    val accent = Color(argb)
    val onAccent = Color(FloatThemeLogic.onAccent(argb))
    val scheme = if (dark) darkColorScheme(primary = accent, onPrimary = onAccent) else lightColorScheme(primary = accent, onPrimary = onAccent)
    MaterialTheme(colorScheme = scheme, content = content)
}
