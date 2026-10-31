package com.example.concentrato.presentation.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.MaterialTheme

/*
 * A fixed (non-dynamic) scheme so each phase keeps a stable colour: tomato for focus (primary),
 * teal for rest (secondary), amber for away (tertiary). Colour is never the only cue — every phase
 * also has a text label and an icon.
 */
private val ConcentratoColors = ColorScheme(
    primary = Color(0xFFFF8A6B),
    primaryDim = Color(0xFFE07257),
    primaryContainer = Color(0xFF7A2A14),
    onPrimary = Color(0xFF3A0A00),
    onPrimaryContainer = Color(0xFFFFDAD2),
    secondary = Color(0xFF7FD6C2),
    secondaryDim = Color(0xFF63B9A6),
    secondaryContainer = Color(0xFF005144),
    onSecondary = Color(0xFF00382E),
    onSecondaryContainer = Color(0xFFA0F2DD),
    tertiary = Color(0xFFFFC870),
    tertiaryDim = Color(0xFFE3AD55),
    tertiaryContainer = Color(0xFF5C4200),
    onTertiary = Color(0xFF402D00),
    onTertiaryContainer = Color(0xFFFFDEA8),
)

@Composable
fun ConcentratoTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = ConcentratoColors, content = content)
}
