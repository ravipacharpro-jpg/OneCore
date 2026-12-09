package ai.onecore.core.design

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

object OneCoreTokens {
    object Colors {
        val Charcoal = Color(0xFF252C36)
        val Mint = Color(0xFF5CE09A)
        val MintMuted = Color(0xFF2B6F4D)
        val DarkBg = Color(0xFF111317)
        val DarkSurface = Color(0xFF1A1D24)
        val DarkCard = Color(0xFF222630)
        val LightBg = Color(0xFFF6F7F9)
        val LightSurface = Color(0xFFFFFFFF)
        val LightCard = Color(0xFFEEF1F5)
        val TextMutedDark = Color(0xFF9AA3B2)
        val TextMutedLight = Color(0xFF5D6675)
        val HairlineDark = Color(0x14FFFFFF)
        val HairlineLight = Color(0x14000000)
        val Danger = Color(0xFFE5534B)
    }

    object Radii {
        val Squircle = RoundedCornerShape(20.dp)
        val Card = RoundedCornerShape(16.dp)
        val Input = RoundedCornerShape(24.dp)
        val Pill = RoundedCornerShape(999.dp)
        val SheetTop = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    }

    object Motion {
        fun <T> snappySpring() = spring<T>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        )

        fun <T> sheetSpring() = spring<T>(
            dampingRatio = 0.86f,
            stiffness = Spring.StiffnessMediumLow,
        )
    }
}

private val OneCoreDarkColors = darkColorScheme(
    primary = OneCoreTokens.Colors.Mint,
    onPrimary = Color(0xFF0B1F14),
    secondary = OneCoreTokens.Colors.Charcoal,
    onSecondary = Color.White,
    background = OneCoreTokens.Colors.DarkBg,
    onBackground = Color(0xFFF2F4F8),
    surface = OneCoreTokens.Colors.DarkSurface,
    onSurface = Color(0xFFF2F4F8),
    surfaceVariant = OneCoreTokens.Colors.DarkCard,
    onSurfaceVariant = OneCoreTokens.Colors.TextMutedDark,
    outlineVariant = OneCoreTokens.Colors.HairlineDark,
    error = OneCoreTokens.Colors.Danger,
)

private val OneCorePitchDarkColors = darkColorScheme(
    primary = OneCoreTokens.Colors.Mint,
    onPrimary = Color(0xFF0B1F14),
    secondary = OneCoreTokens.Colors.Charcoal,
    onSecondary = Color.White,
    background = Color(0xFF000000),
    onBackground = Color(0xFFF5F7FA),
    surface = Color(0xFF07080A),
    onSurface = Color(0xFFF5F7FA),
    surfaceVariant = Color(0xFF101318),
    onSurfaceVariant = OneCoreTokens.Colors.TextMutedDark,
    outlineVariant = OneCoreTokens.Colors.HairlineDark,
    error = OneCoreTokens.Colors.Danger,
)

private val OneCoreLightColors = lightColorScheme(
    primary = OneCoreTokens.Colors.Charcoal,
    onPrimary = Color.White,
    secondary = OneCoreTokens.Colors.Mint,
    onSecondary = Color(0xFF0B1F14),
    background = OneCoreTokens.Colors.LightBg,
    onBackground = Color(0xFF141820),
    surface = OneCoreTokens.Colors.LightSurface,
    onSurface = Color(0xFF141820),
    surfaceVariant = OneCoreTokens.Colors.LightCard,
    onSurfaceVariant = OneCoreTokens.Colors.TextMutedLight,
    outlineVariant = OneCoreTokens.Colors.HairlineLight,
    error = OneCoreTokens.Colors.Danger,
)

@Composable
fun OneCoreTheme(
    darkTheme: Boolean = true,
    themeMode: String = "default",
    content: @Composable () -> Unit,
) {
    val scheme = when (themeMode) {
        "light" -> OneCoreLightColors
        "dark" -> OneCorePitchDarkColors
        else -> if (darkTheme) OneCoreDarkColors else OneCoreLightColors
    }
    val baseDensity = LocalDensity.current
    val clampedDensity = Density(
        density = baseDensity.density,
        fontScale = baseDensity.fontScale.coerceIn(0.85f, 1.15f),
    )
    CompositionLocalProvider(LocalDensity provides clampedDensity) {
        MaterialTheme(
            colorScheme = scheme,
            content = content,
        )
    }
}
