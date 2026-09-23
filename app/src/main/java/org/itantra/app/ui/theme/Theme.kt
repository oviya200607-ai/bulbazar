package org.itantra.app.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

data class ITantraPalette(
    val isDark: Boolean,
    val deepSpace: Color,
    val deepSpaceTop: Color,
    val deepSpaceBottom: Color,
    val panel: Color,
    val panelLifted: Color,
    val glassBorder: Color,
    val glassBorderActive: Color,
    val saffron: Color,
    val aqua: Color,
    val mist: Color,
    val muted: Color,
    val alert: Color,
    val alertGlass: Color,
    val alertGlassBorder: Color,
    val primaryAction: Color,
    val onPrimaryAction: Color,
    val chipBg: Color,
    val chipBorder: Color,
    val liquidGlassSurface: Brush,
    val liquidGlassSurfaceLifted: Brush,
    val liquidGlassBorder: Brush,
    val liquidGlassBorderActive: Brush,
    val liquidGlassDark: Brush,
)

val LightPalette = ITantraPalette(
    isDark = false,
    deepSpace = Color(0xFFF4F6F9),
    deepSpaceTop = Color(0xFFFFFFFF),
    deepSpaceBottom = Color(0xFFE5E9F0),
    panel = Color(0xE8FFFFFF),
    panelLifted = Color(0xD8F1F5F9),
    glassBorder = Color(0x200F172A),
    glassBorderActive = Color(0x380F172A),
    saffron = Color(0xFF0F172A),
    aqua = Color(0xFF334155),
    mist = Color(0xFF0F172A),
    muted = Color(0xFF64748B),
    alert = Color(0xFFEF4444),
    alertGlass = Color(0x1CEF4444),
    alertGlassBorder = Color(0x48EF4444),
    primaryAction = Color(0xFF0F172A),
    onPrimaryAction = Color.White,
    chipBg = Color(0xFFF1F5F9),
    chipBorder = Color(0x200F172A),
    liquidGlassSurface = Brush.verticalGradient(
        listOf(Color(0xF9FFFFFF), Color(0xE2FFFFFF), Color(0xD0EEF4F8))
    ),
    liquidGlassSurfaceLifted = Brush.verticalGradient(
        listOf(Color(0xFFFFFFFF), Color(0xF0FFFFFF), Color(0xDEE2E8F0))
    ),
    liquidGlassBorder = Brush.verticalGradient(
        listOf(Color(0xFFFFFFFF), Color(0x320F172A), Color(0x220F172A))
    ),
    liquidGlassBorderActive = Brush.verticalGradient(
        listOf(Color(0xFFFFFFFF), Color(0x600F172A), Color(0x3C0F172A))
    ),
    liquidGlassDark = Brush.verticalGradient(
        listOf(Color(0xFF1E293B), Color(0xFF0F172A))
    ),
)

val DarkPalette = ITantraPalette(
    isDark = true,
    deepSpace = Color(0xFF0B111D),
    deepSpaceTop = Color(0xFF0F172A),
    deepSpaceBottom = Color(0xFF060910),
    panel = Color(0xCC1E293B),
    panelLifted = Color(0xE028384F),
    glassBorder = Color(0x3594A3B8),
    glassBorderActive = Color(0x6538BDF8),
    saffron = Color(0xFF38BDF8),
    aqua = Color(0xFF94A3B8),
    mist = Color(0xFFF8FAFC),
    muted = Color(0xFF94A3B8),
    alert = Color(0xFFF87171),
    alertGlass = Color(0x2CF87171),
    alertGlassBorder = Color(0x66F87171),
    primaryAction = Color(0xFF38BDF8),
    onPrimaryAction = Color(0xFF0B111D),
    chipBg = Color(0xFF1E293B),
    chipBorder = Color(0x3594A3B8),
    liquidGlassSurface = Brush.verticalGradient(
        listOf(Color(0xD81E293B), Color(0xC0172033), Color(0xB00F172A))
    ),
    liquidGlassSurfaceLifted = Brush.verticalGradient(
        listOf(Color(0xE828384F), Color(0xD81E293B))
    ),
    liquidGlassBorder = Brush.verticalGradient(
        listOf(Color(0x4594A3B8), Color(0x1C94A3B8))
    ),
    liquidGlassBorderActive = Brush.verticalGradient(
        listOf(Color(0x8538BDF8), Color(0x3538BDF8))
    ),
    liquidGlassDark = Brush.verticalGradient(
        listOf(Color(0xFF0F172A), Color(0xFF020617))
    ),
)

val LocalITantraColors = staticCompositionLocalOf { LightPalette }

val DeepSpace: Color @Composable get() = LocalITantraColors.current.deepSpace
val DeepSpaceTop: Color @Composable get() = LocalITantraColors.current.deepSpaceTop
val DeepSpaceBottom: Color @Composable get() = LocalITantraColors.current.deepSpaceBottom
val Panel: Color @Composable get() = LocalITantraColors.current.panel
val PanelLifted: Color @Composable get() = LocalITantraColors.current.panelLifted
val GlassBorder: Color @Composable get() = LocalITantraColors.current.glassBorder
val GlassBorderActive: Color @Composable get() = LocalITantraColors.current.glassBorderActive
val Saffron: Color @Composable get() = LocalITantraColors.current.saffron
val Aqua: Color @Composable get() = LocalITantraColors.current.aqua
val Mist: Color @Composable get() = LocalITantraColors.current.mist
val Muted: Color @Composable get() = LocalITantraColors.current.muted
val Alert: Color @Composable get() = LocalITantraColors.current.alert
val AlertGlass: Color @Composable get() = LocalITantraColors.current.alertGlass
val AlertGlassBorder: Color @Composable get() = LocalITantraColors.current.alertGlassBorder
val PrimaryAction: Color @Composable get() = LocalITantraColors.current.primaryAction
val OnPrimaryAction: Color @Composable get() = LocalITantraColors.current.onPrimaryAction
val ChipBg: Color @Composable get() = LocalITantraColors.current.chipBg
val ChipBorder: Color @Composable get() = LocalITantraColors.current.chipBorder
val IsDarkTheme: Boolean @Composable get() = LocalITantraColors.current.isDark

val LiquidGlassSurface: Brush @Composable get() = LocalITantraColors.current.liquidGlassSurface
val LiquidGlassSurfaceLifted: Brush @Composable get() = LocalITantraColors.current.liquidGlassSurfaceLifted
val LiquidGlassBorder: Brush @Composable get() = LocalITantraColors.current.liquidGlassBorder
val LiquidGlassBorderActive: Brush @Composable get() = LocalITantraColors.current.liquidGlassBorderActive
val LiquidGlassDark: Brush @Composable get() = LocalITantraColors.current.liquidGlassDark

@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(20.dp),
    selected: Boolean = false,
    elevation: Dp = 5.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val isDark = IsDarkTheme
    val bg = if (selected) LiquidGlassSurfaceLifted else LiquidGlassSurface
    val border = if (selected) LiquidGlassBorderActive else LiquidGlassBorder
    val effElevation = if (selected) elevation + 3.dp else elevation
    val ambientColor = if (isDark) Color(0x50000000) else Color(0x180F172A)
    val spotColor = if (isDark) Color(0x70000000) else Color(0x220F172A)

    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier
                .shadow(effElevation, shape, ambientColor = ambientColor, spotColor = spotColor)
                .background(bg, shape)
                .border(BorderStroke(1.dp, border), shape),
            shape = shape,
            color = Color.Transparent,
            content = content,
        )
    } else {
        Surface(
            modifier = modifier
                .shadow(effElevation, shape, ambientColor = ambientColor, spotColor = spotColor)
                .background(bg, shape)
                .border(BorderStroke(1.dp, border), shape),
            shape = shape,
            color = Color.Transparent,
            content = content,
        )
    }
}

private val ITantraLightMaterialColors = lightColorScheme(
    primary = Color(0xFF0F172A),
    onPrimary = Color.White,
    primaryContainer = Color(0x140F172A),
    onPrimaryContainer = Color(0xFF0F172A),
    secondary = Color(0xFF334155),
    onSecondary = Color.White,
    secondaryContainer = Color(0x100F172A),
    onSecondaryContainer = Color(0xFF0F172A),
    background = Color(0xFFF4F6F9),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xE8FFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xD8F1F5F9),
    onSurfaceVariant = Color(0xFF64748B),
    error = Color(0xFFEF4444),
    onError = Color.White,
    outline = Color(0x200F172A),
    inverseSurface = Color(0xFF0F172A),
    inverseOnSurface = Color.White,
    inversePrimary = Color(0xFF0F172A),
)

private val ITantraDarkMaterialColors = darkColorScheme(
    primary = Color(0xFF38BDF8),
    onPrimary = Color(0xFF0B111D),
    primaryContainer = Color(0x2538BDF8),
    onPrimaryContainer = Color(0xFF38BDF8),
    secondary = Color(0xFF94A3B8),
    onSecondary = Color(0xFF0B111D),
    secondaryContainer = Color(0x2094A3B8),
    onSecondaryContainer = Color(0xFFF8FAFC),
    background = Color(0xFF0B111D),
    onBackground = Color(0xFFF8FAFC),
    surface = Color(0xCC1E293B),
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = Color(0xE028384F),
    onSurfaceVariant = Color(0xFF94A3B8),
    error = Color(0xFFF87171),
    onError = Color(0xFF0B111D),
    outline = Color(0x3594A3B8),
    inverseSurface = Color(0xFFF8FAFC),
    inverseOnSurface = Color(0xFF0B111D),
    inversePrimary = Color(0xFF38BDF8),
)

@Composable
fun ITantraTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkPalette else LightPalette
    val materialColors = if (darkTheme) ITantraDarkMaterialColors else ITantraLightMaterialColors

    CompositionLocalProvider(LocalITantraColors provides palette) {
        MaterialTheme(colorScheme = materialColors, content = content)
    }
}
