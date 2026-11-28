package com.focusguard.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Palette "Midnight Violet": indigo-black canvas, violet glow + accent, lavender-white call-to-action. Always dark. */
object Fg {
    val Bg = Color(0xFF0C0B12)
    val Glow = Color(0xFF2B1D55)
    val Card = Color(0xFF17151F)
    val CardHigh = Color(0xFF221F2D)
    val Stroke = Color(0xFF2B2838)
    val RingTrack = Color(0xFF211E2B)
    val NavBg = Color(0xFF09080E)
    val Accent = Color(0xFFA78BFA)
    val AccentDark = Color(0xFF7C3AED)
    val OnAccent = Color(0xFF160B33)
    val Orange = Color(0xFFFF9F43)
    val Red = Color(0xFFFF6B81)
    val Gold = Color(0xFFFFC857)
    val Text = Color(0xFFF4F2FA)
    val TextDim = Color(0xFF9D98AD)
    val Cream = Color(0xFFF5F3FF)
    val OnCream = Color(0xFF1E1240)
}

private val Scheme = darkColorScheme(
    primary = Fg.Accent,
    onPrimary = Fg.OnAccent,
    secondary = Fg.Orange,
    background = Fg.Bg,
    onBackground = Fg.Text,
    surface = Fg.Card,
    onSurface = Fg.Text,
    surfaceVariant = Fg.CardHigh,
    onSurfaceVariant = Fg.TextDim,
    surfaceContainer = Fg.Card,
    surfaceContainerHigh = Fg.CardHigh,
    surfaceContainerLow = Fg.Card,
    outline = Fg.Stroke,
    error = Fg.Red,
)

private val Type = Typography(
    headlineLarge = TextStyle(fontSize = 44.sp, fontWeight = FontWeight.Bold, color = Fg.Text),
    headlineSmall = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Fg.Text),
    titleLarge = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Fg.Text),
    titleMedium = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Fg.Text),
    bodyLarge = TextStyle(fontSize = 16.sp, color = Fg.Text),
    bodyMedium = TextStyle(fontSize = 14.sp, color = Fg.TextDim),
    labelLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
)

@Composable
fun FocusGuardTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = Scheme,
        typography = Type,
        shapes = Shapes(
            small = RoundedCornerShape(14.dp),
            medium = RoundedCornerShape(22.dp),
            large = RoundedCornerShape(28.dp),
            extraLarge = RoundedCornerShape(32.dp),
        ),
        content = content,
    )
}
