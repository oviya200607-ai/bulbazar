package org.itantra.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val DeepSpace = Color(0xFFF5F7FB)
val Panel = Color(0xEFFFFFFF)
val PanelLifted = Color(0xFFE7ECF4)
val Saffron = Color(0xFF315FDB)
val Aqua = Color(0xFF078C82)
val Mist = Color(0xFF152033)
val Muted = Color(0xFF68768B)
val Alert = Color(0xFFC63D55)

private val ITantraColors = lightColorScheme(
    primary = Saffron,
    onPrimary = Color.White,
    secondary = Aqua,
    onSecondary = Color.White,
    background = DeepSpace,
    onBackground = Mist,
    surface = Panel,
    onSurface = Mist,
    surfaceVariant = PanelLifted,
    onSurfaceVariant = Muted,
    error = Alert,
)

@Composable
fun ITantraTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = ITantraColors, content = content)
}
