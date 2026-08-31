package org.itantra.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val DeepSpace = Color(0xFF111316)
val Panel = Color(0xB82A2D31)
val PanelLifted = Color(0xCC45484E)
val Saffron = Color(0xFFD9B477)
val Aqua = Color(0xFF82B8A9)
val Mist = Color(0xFFF7F5F1)
val Muted = Color(0xFFB8B5B0)
val Alert = Color(0xFFD7475F)

private val ITantraColors = darkColorScheme(
    primary = Saffron,
    onPrimary = Color(0xFF18191C),
    primaryContainer = Color(0xFF4A4032),
    onPrimaryContainer = Mist,
    secondary = Aqua,
    onSecondary = Color(0xFF111316),
    secondaryContainer = Color(0xFF3C453F),
    onSecondaryContainer = Mist,
    background = DeepSpace,
    onBackground = Mist,
    surface = Panel,
    onSurface = Mist,
    surfaceVariant = PanelLifted,
    onSurfaceVariant = Muted,
    error = Alert,
    onError = Color.White,
    outline = Color(0xFF777A80),
    inverseSurface = Color(0xF22A2D31),
    inverseOnSurface = Mist,
    inversePrimary = Saffron,
)

@Composable
fun ITantraTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = ITantraColors, content = content)
}
