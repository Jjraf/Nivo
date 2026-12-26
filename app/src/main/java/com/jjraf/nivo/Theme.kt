package com.jjraf.nivo

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Colours taken from the reference recording. */
object N {
    val Bg = Color(0xFF020810)
    val Card = Color(0xFF1B2129)
    val Tile = Color(0xFF2B3139)
    val Nav = Color(0xFF0F1823)
    val Sheet = Color(0xFF0B111B)
    val Blue = Color(0xFFA0C8FE)
    val OnBlue = Color(0xFF0B2E57)
    val Strong = Color(0xFF2671CB)
    val Seg = Color(0xFF0A2443)
    val Indicator = Color(0xFF0C3A6B)
    val Text = Color(0xFFEDEFF2)
    val Sub = Color(0xFFC2C7CF)
    val Faint = Color(0xFF7E8792)
    val Line = Color(0xFF2E353D)
    val Amber = Color(0xFF4A381F)
    val AmberText = Color(0xFFF5B95C)
    val Green = Color(0xFF1F4A2B)
    val GreenText = Color(0xFF8DE3A2)
    val Red = Color(0xFFF2545B)
    val Orange = Color(0xFFFF8A00)
    val Night = Color(0xFF5E8FD8)
}

/** Route colours on the map: runs and lifts. */
val RunColor = N.Blue
val LiftColor = N.AmberText

@Composable
fun NivoTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = N.Blue,
        onPrimary = N.OnBlue,
        background = N.Bg,
        surface = N.Bg,
        surfaceContainer = N.Nav,
        surfaceContainerLow = N.Sheet,
        surfaceContainerHigh = N.Card,
        surfaceContainerHighest = N.Tile,
        secondaryContainer = N.Indicator,
        onSecondaryContainer = N.Blue,
        onSurface = N.Text,
        onSurfaceVariant = N.Sub,
        outline = N.Faint,
        error = N.Red
    ),
    content = content
)
