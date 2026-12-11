package com.filmcraft.design

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * FilmCraft visual identity: near-black body, warm paper-white engraving, a single amber accent
 * (used only for active/manual state), and a red signal for warnings. Numeric readouts use a
 * monospaced face so values do not jitter as they change.
 */
object FcColors {
    val Ink = Color(0xFF0B0B0C)
    val Body = Color(0xFF141416)
    val Panel = Color(0xFF1C1C1F)
    val Line = Color(0xFF2C2C30)
    val Paper = Color(0xFFEDE8DF)
    val Muted = Color(0xFF8E897F)
    val Faint = Color(0xFF55524C)
    val Amber = Color(0xFFE8A33D)
    val Signal = Color(0xFFD9533F)
    val Ok = Color(0xFF8FB996)
}

object FcType {
    val Readout = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = FcColors.Paper, letterSpacing = 0.2.sp)
    val ReadoutSmall = Readout.copy(fontSize = 11.sp)
    val Label = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = FcColors.Muted, letterSpacing = 1.4.sp)
    val Title = TextStyle(fontFamily = FontFamily.Serif, fontSize = 22.sp, fontWeight = FontWeight.Normal, color = FcColors.Paper, letterSpacing = 0.3.sp)
    val Body = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 14.sp, color = FcColors.Paper, lineHeight = 20.sp)
    /** Small monospaced caps for instrument labels, chips and section captions. */
    val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = FcColors.Paper, letterSpacing = 1.2.sp)
    val Caption = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 12.sp, color = FcColors.Muted, lineHeight = 16.sp)
}

@Composable
fun FilmCraftTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = FcColors.Amber, onPrimary = FcColors.Ink,
            background = FcColors.Ink, onBackground = FcColors.Paper,
            surface = FcColors.Body, onSurface = FcColors.Paper,
            surfaceVariant = FcColors.Panel, onSurfaceVariant = FcColors.Muted,
            outline = FcColors.Line, error = FcColors.Signal,
        ),
        content = content,
    )
}
