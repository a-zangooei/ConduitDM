package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.domain.model.AccentPreset
import com.example.domain.model.ThemeMode

object ConduitSpacing {
  val xs = 4.dp
  val sm = 8.dp
  val md = 12.dp
  val lg = 16.dp
  val xl = 24.dp
}

@Immutable
data class ConduitSemanticColors(
  val success: Color,
  val successContainer: Color,
  val warning: Color,
  val warningContainer: Color,
  val danger: Color,
  val dangerContainer: Color,
  val cardBorder: Color,
  val mutedText: Color
)

val LocalConduitColors = staticCompositionLocalOf {
  ConduitSemanticColors(
    success = StatusEmeraldDark,
    successContainer = StatusEmeraldContainerDark,
    warning = StatusAmberDark,
    warningContainer = StatusAmberContainerDark,
    danger = StatusCrimsonDark,
    dangerContainer = StatusCrimsonContainerDark,
    cardBorder = DarkOutlineSubtle,
    mutedText = DarkOnSurfaceMuted
  )
}

private data class AccentTokens(
  val primary: Color,
  val onPrimary: Color,
  val primaryContainer: Color,
  val onPrimaryContainer: Color
)

private fun accentTokensFor(preset: AccentPreset, useDark: Boolean): AccentTokens =
  if (useDark) {
    when (preset) {
      AccentPreset.CYAN -> AccentTokens(DarkPrimary, DarkOnPrimary, DarkPrimaryContainer, DarkOnPrimaryContainer)
      AccentPreset.INDIGO -> AccentTokens(IndigoDarkPrimary, IndigoDarkOnPrimary, IndigoDarkPrimaryContainer, IndigoDarkOnPrimaryContainer)
      AccentPreset.EMERALD -> AccentTokens(EmeraldDarkPrimary, EmeraldDarkOnPrimary, EmeraldDarkPrimaryContainer, EmeraldDarkOnPrimaryContainer)
      AccentPreset.AMBER -> AccentTokens(AmberDarkPrimary, AmberDarkOnPrimary, AmberDarkPrimaryContainer, AmberDarkOnPrimaryContainer)
    }
  } else {
    when (preset) {
      AccentPreset.CYAN -> AccentTokens(LightPrimary, LightOnPrimary, LightPrimaryContainer, LightOnPrimaryContainer)
      AccentPreset.INDIGO -> AccentTokens(IndigoLightPrimary, IndigoLightOnPrimary, IndigoLightPrimaryContainer, IndigoLightOnPrimaryContainer)
      AccentPreset.EMERALD -> AccentTokens(EmeraldLightPrimary, EmeraldLightOnPrimary, EmeraldLightPrimaryContainer, EmeraldLightOnPrimaryContainer)
      AccentPreset.AMBER -> AccentTokens(AmberLightPrimary, AmberLightOnPrimary, AmberLightPrimaryContainer, AmberLightOnPrimaryContainer)
    }
  }

fun accentSwatchColor(preset: AccentPreset, useDark: Boolean = true): Color =
  accentTokensFor(preset, useDark).primary

private fun buildDarkColorScheme(preset: AccentPreset) = accentTokensFor(preset, useDark = true).let { accent ->
  darkColorScheme(
    primary = accent.primary,
    onPrimary = accent.onPrimary,
    primaryContainer = accent.primaryContainer,
    onPrimaryContainer = accent.onPrimaryContainer,
    secondary = DarkSecondary,
    onSecondary = DarkBackground,
    secondaryContainer = DarkSecondaryContainer,
    onSecondaryContainer = DarkOnSecondaryContainer,
    tertiary = StatusEmeraldDark,
    background = DarkBackground,
    onBackground = DarkOnSurface,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceMuted,
    outline = DarkOutline,
    outlineVariant = DarkOutlineSubtle,
    error = StatusCrimsonDark,
    onError = StatusOnErrorDark,
    errorContainer = StatusCrimsonContainerDark,
    onErrorContainer = StatusOnErrorContainerDark
  )
}

private fun buildLightColorScheme(preset: AccentPreset) = accentTokensFor(preset, useDark = false).let { accent ->
  lightColorScheme(
    primary = accent.primary,
    onPrimary = accent.onPrimary,
    primaryContainer = accent.primaryContainer,
    onPrimaryContainer = accent.onPrimaryContainer,
    secondary = LightSecondary,
    onSecondary = Color.White,
    secondaryContainer = LightSecondaryContainer,
    onSecondaryContainer = LightOnSecondaryContainer,
    tertiary = StatusEmeraldLight,
    background = LightBackground,
    onBackground = LightOnSurface,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceMuted,
    outline = LightOutline,
    outlineVariant = LightOutlineSubtle,
    error = StatusCrimsonLight,
    onError = StatusOnErrorLight,
    errorContainer = StatusCrimsonContainerLight,
    onErrorContainer = StatusOnErrorContainerLight
  )
}

private val ConduitShapes = Shapes(
  small = RoundedCornerShape(8.dp),
  medium = RoundedCornerShape(12.dp),
  large = RoundedCornerShape(16.dp),
  extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun ConduitTheme(
  themeMode: ThemeMode = ThemeMode.DARK,
  accentPreset: AccentPreset = AccentPreset.CYAN,
  dynamicColor: Boolean = false,
  content: @Composable () -> Unit
) {
  val useDark = when (themeMode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
  }

  val isDynamic = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
  val colorScheme = when {
    isDynamic -> {
      val context = LocalContext.current
      if (useDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    useDark -> buildDarkColorScheme(accentPreset)
    else -> buildLightColorScheme(accentPreset)
  }

  val semanticColors = if (useDark) {
    ConduitSemanticColors(
      success = StatusEmeraldDark,
      successContainer = StatusEmeraldContainerDark,
      warning = StatusAmberDark,
      warningContainer = StatusAmberContainerDark,
      danger = StatusCrimsonDark,
      dangerContainer = StatusCrimsonContainerDark,
      cardBorder = if (isDynamic) colorScheme.outlineVariant else DarkOutlineSubtle,
      mutedText = if (isDynamic) colorScheme.onSurfaceVariant else DarkOnSurfaceMuted
    )
  } else {
    ConduitSemanticColors(
      success = StatusEmeraldLight,
      successContainer = StatusEmeraldContainerLight,
      warning = StatusAmberLight,
      warningContainer = StatusAmberContainerLight,
      danger = StatusCrimsonLight,
      dangerContainer = StatusCrimsonContainerLight,
      cardBorder = if (isDynamic) colorScheme.outlineVariant else LightOutlineSubtle,
      mutedText = if (isDynamic) colorScheme.onSurfaceVariant else LightOnSurfaceMuted
    )
  }

  CompositionLocalProvider(LocalConduitColors provides semanticColors) {
    MaterialTheme(
      colorScheme = colorScheme,
      typography = ConduitTypography,
      shapes = ConduitShapes,
      content = content
    )
  }
}

object ConduitThemeExtras {
  val colors: ConduitSemanticColors
    @Composable get() = LocalConduitColors.current
}
