package com.leafvibe.leafgif.theme

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.json.JSONObject

/** Couleurs et thèmes internes à LeafGIF (palette signature Néon violet). */
object GifThemeInfo { const val VERSION = "1.0" }

enum class GifThemeMode(val label: String) {
    AUTO("Automatique"), LIGHT("Clair"), DARK("Sombre")
}

data class GifPalette(
    val id: String, val name: String,
    val lightPrimary: Color, val lightBackground: Color, val lightSurface: Color,
    val darkPrimary: Color, val darkBackground: Color, val darkSurface: Color,
    val accent: Color
)

object GifPalettes {
    val all: List<GifPalette> = listOf(
        // Palette signature de LeafGIF
        GifPalette("neon-violet", "Néon violet",
            Color(0xFF7C3AED), Color(0xFFF5F0FF), Color(0xFFFFFFFF),
            Color(0xFFC4B5FD), Color(0xFF17102B), Color(0xFF241845), Color(0xFFEC4899)),
        GifPalette("foret", "Forêt",
            Color(0xFF28734A), Color(0xFFF1F7F0), Color(0xFFFFFFFF),
            Color(0xFF8FD6A8), Color(0xFF0E2117), Color(0xFF183524), Color(0xFFD9A441)),
        GifPalette("ocean", "Océan",
            Color(0xFF0369A1), Color(0xFFEFF7FC), Color(0xFFFFFFFF),
            Color(0xFF7DD3FC), Color(0xFF08202E), Color(0xFF0E3145), Color(0xFF2DD4BF)),
        GifPalette("soleil", "Soleil",
            Color(0xFFD97706), Color(0xFFFFF8E7), Color(0xFFFFFFFF),
            Color(0xFFFCD34D), Color(0xFF2A1D05), Color(0xFF3D2C0A), Color(0xFFF97316)),
        GifPalette("nuit", "Nuit",
            Color(0xFF4338CA), Color(0xFFF2F2FA), Color(0xFFFFFFFF),
            Color(0xFFA5B4FC), Color(0xFF10101F), Color(0xFF1B1B30), Color(0xFF818CF8)),
        GifPalette("bonbon", "Bonbon",
            Color(0xFFDB2777), Color(0xFFFFF0F6), Color(0xFFFFFFFF),
            Color(0xFFF9A8D4), Color(0xFF2B0E1C), Color(0xFF3D1730), Color(0xFFA78BFA)),
        GifPalette("terre", "Terre",
            Color(0xFF92400E), Color(0xFFFAF3EB), Color(0xFFFFFFFF),
            Color(0xFFFDBA74), Color(0xFF241407), Color(0xFF36220F), Color(0xFF65A30D))
    )
    fun byId(id: String): GifPalette = all.firstOrNull { it.id == id } ?: all.first()

    /** Couleurs proposées pour les catégories et l'accent libre. */
    val swatches: List<Color> = listOf(
        Color(0xFF7C3AED), Color(0xFFEC4899), Color(0xFF28734A), Color(0xFF0369A1),
        Color(0xFFD97706), Color(0xFFDB2777), Color(0xFF92400E), Color(0xFF0F766E),
        Color(0xFFDC2626), Color(0xFF2563EB), Color(0xFF65A30D), Color(0xFF9333EA)
    )
}

data class GifThemeSettings(
    val paletteId: String = "neon-violet",
    val mode: GifThemeMode = GifThemeMode.AUTO,
    val accentArgb: Int? = null
) {
}

class GifThemeStore(context: Context) {
    private val prefs = context.getSharedPreferences("leafgif_theme", Context.MODE_PRIVATE)
    fun load(): GifThemeSettings = GifThemeSettings(
        paletteId = GifPalettes.byId(prefs.getString("paletteId", "neon-violet") ?: "neon-violet").id,
        mode = GifThemeMode.entries.firstOrNull { it.name == prefs.getString("mode", "AUTO") }
            ?: GifThemeMode.AUTO,
        accentArgb = if (prefs.contains("accentArgb")) prefs.getInt("accentArgb", 0) else null
    )
    fun save(s: GifThemeSettings) {
        val e = prefs.edit().putString("paletteId", s.paletteId).putString("mode", s.mode.name)
        if (s.accentArgb == null) e.remove("accentArgb") else e.putInt("accentArgb", s.accentArgb)
        e.apply()
    }
}

@Composable
fun leafGifColorScheme(settings: GifThemeSettings): ColorScheme {
    val palette = GifPalettes.byId(settings.paletteId)
    val dark = when (settings.mode) {
        GifThemeMode.AUTO -> isSystemInDarkTheme()
        GifThemeMode.LIGHT -> false
        GifThemeMode.DARK -> true
    }
    val accent = settings.accentArgb?.let { Color(it) } ?: palette.accent
    return if (dark) darkColorScheme(
        primary = palette.darkPrimary, secondary = accent,
        background = palette.darkBackground, surface = palette.darkSurface,
        onPrimary = Color(0xFF17102B)
    ) else lightColorScheme(
        primary = palette.lightPrimary, secondary = accent,
        background = palette.lightBackground, surface = palette.lightSurface,
        onPrimary = Color.White
    )
}

fun Color.toHex(): String = "#%06X".format(toArgb() and 0xFFFFFF)
fun parseHexColor(text: String): Color? = try {
    val clean = text.trim().removePrefix("#")
    if (clean.length == 6) Color(("FF$clean").toLong(16).toInt()) else null
} catch (_: Exception) { null }
