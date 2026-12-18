package com.comicpdf.reader.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val ComicBg = Color(0xFF101015)
val ComicSurface = Color(0xFF1A1A23)
val ComicSurfaceVariant = Color(0xFF252534)
val ComicAccent = Color(0xFFFF6B4A)
val ComicSecondary = Color(0xFF7C73FF)
val ComicTextPrimary = Color(0xFFF4F4F8)
val ComicTextSecondary = Color(0xFFA0A0B4)

private val ComicDarkColors = darkColorScheme(
    primary = ComicAccent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF47211A),
    onPrimaryContainer = Color(0xFFFFDAD2),
    secondary = ComicSecondary,
    onSecondary = Color.White,
    background = ComicBg,
    onBackground = ComicTextPrimary,
    surface = ComicSurface,
    onSurface = ComicTextPrimary,
    surfaceVariant = ComicSurfaceVariant,
    onSurfaceVariant = ComicTextSecondary,
    outline = Color(0xFF3A3A4E)
)

@Composable
fun ComicPdfTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ComicDarkColors,
        content = content
    )
}
