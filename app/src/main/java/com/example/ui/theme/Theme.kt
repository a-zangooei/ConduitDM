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
import com.example.domain.model.ThemeMode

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
    cardBorder = DarkOutline,
    mutedText = DarkOnSurfaceMuted
  )
}

private val ConduitDarkColorScheme = darkColorScheme(
  primary = DarkPrimary,
  onPrimary = DarkOnPrimary,
  primaryContainer = DarkPrimaryContainer,
  onPrimaryContainer = DarkOnPrimaryContainer,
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
  onError = Color.White,
  errorContainer = StatusCrimsonContainerDark,
  onErrorContainer = StatusCrimsonDark
)

private val ConduitLightColorScheme = lightColorScheme(
  primary = LightPrimary,
  onPrimary = LightOnPrimary,
  primaryContainer = LightPrimaryContainer,
  onPrimaryContainer = LightOnPrimaryContainer,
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
  onError = Color.White,
  errorContainer = StatusCrimsonContainerLight,
  onErrorContainer = StatusCrimsonLight
)

private val ConduitShapes = Shapes(
  small = RoundedCornerShape(8.dp),
  medium = RoundedCornerShape(12.dp),
  large = RoundedCornerShape(16.dp),
  extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun ConduitTheme(
  themeMode: ThemeMode = ThemeMode.DARK,
  dynamicColor: Boolean = false,
  content: @Composable () -> Unit
) {
  val useDark = when (themeMode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
  }

  val colorScheme = when {
    dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
      val context = LocalContext.current
      if (useDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    useDark -> ConduitDarkColorScheme
    else -> ConduitLightColorScheme
  }

  val semanticColors = if (useDark) {
    ConduitSemanticColors(
      success = StatusEmeraldDark,
      successContainer = StatusEmeraldContainerDark,
      warning = StatusAmberDark,
      warningContainer = StatusAmberContainerDark,
      danger = StatusCrimsonDark,
      dangerContainer = StatusCrimsonContainerDark,
      cardBorder = DarkOutline,
      mutedText = DarkOnSurfaceMuted
    )
  } else {
    ConduitSemanticColors(
      success = StatusEmeraldLight,
      successContainer = StatusEmeraldContainerLight,
      warning = StatusAmberLight,
      warningContainer = StatusAmberContainerLight,
      danger = StatusCrimsonLight,
      dangerContainer = StatusCrimsonContainerLight,
      cardBorder = LightOutline,
      mutedText = LightOnSurfaceMuted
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
