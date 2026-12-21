package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.ConduitThemeExtras
import com.example.ui.theme.MonoMetricStyle

enum class PillTone { NEUTRAL, PRIMARY, SUCCESS, WARNING, DANGER }

@Composable
fun TelemetryCard(
  modifier: Modifier = Modifier,
  onClick: (() -> Unit)? = null,
  content: @Composable ColumnScope.() -> Unit
) {
  val border = BorderStroke(1.dp, ConduitThemeExtras.colors.cardBorder)
  if (onClick != null) {
    Surface(
      onClick = onClick,
      modifier = modifier.fillMaxWidth(),
      shape = MaterialTheme.shapes.large,
      color = MaterialTheme.colorScheme.surfaceVariant,
      tonalElevation = 1.dp,
      border = border
    ) {
      Column(modifier = Modifier.padding(16.dp), content = content)
    }
  } else {
    Surface(
      modifier = modifier.fillMaxWidth(),
      shape = MaterialTheme.shapes.large,
      color = MaterialTheme.colorScheme.surfaceVariant,
      tonalElevation = 1.dp,
      border = border
    ) {
      Column(modifier = Modifier.padding(16.dp), content = content)
    }
  }
}

@Composable
fun StatusPill(
  text: String,
  tone: PillTone = PillTone.NEUTRAL,
  modifier: Modifier = Modifier,
  showDot: Boolean = false
) {
  val semantic = ConduitThemeExtras.colors
  val (bg, fg) = when (tone) {
    PillTone.PRIMARY -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
    PillTone.SUCCESS -> semantic.successContainer to semantic.success
    PillTone.WARNING -> semantic.warningContainer to semantic.warning
    PillTone.DANGER -> semantic.dangerContainer to semantic.danger
    PillTone.NEUTRAL -> MaterialTheme.colorScheme.surface to semantic.mutedText
  }

  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(999.dp),
    color = bg
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
      if (showDot) {
        Box(
          modifier = Modifier
            .size(6.dp)
            .clip(CircleShape)
            .background(fg)
        )
      }
      Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = fg,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
    }
  }
}

@Composable
fun SectionHeader(
  title: String,
  modifier: Modifier = Modifier,
  actionLabel: String? = null,
  onActionClick: (() -> Unit)? = null
) {
  Row(
    modifier = modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.titleMedium,
      color = MaterialTheme.colorScheme.onBackground
    )
    if (actionLabel != null && onActionClick != null) {
      TextButton(onClick = onActionClick) {
        Text(text = actionLabel, style = MaterialTheme.typography.labelLarge)
      }
    }
  }
}

@Composable
fun MetricTile(
  label: String,
  value: String,
  icon: ImageVector,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  accent: Color = MaterialTheme.colorScheme.primary
) {
  TelemetryCard(modifier = modifier) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      Box(
        modifier = Modifier
          .size(30.dp)
          .clip(RoundedCornerShape(8.dp))
          .background(accent.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center
      ) {
        Icon(
          imageVector = icon,
          contentDescription = null,
          tint = accent,
          modifier = Modifier.size(18.dp)
        )
      }
      Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = ConduitThemeExtras.colors.mutedText,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
    }
    Spacer(modifier = Modifier.height(10.dp))
    Text(
      text = value,
      style = MonoMetricStyle,
      color = MaterialTheme.colorScheme.onSurface,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
    if (subtitle != null) {
      Spacer(modifier = Modifier.height(2.dp))
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = ConduitThemeExtras.colors.mutedText,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
    }
  }
}

@Composable
fun EmptyStatePanel(
  icon: ImageVector,
  title: String,
  description: String,
  modifier: Modifier = Modifier,
  actionLabel: String? = null,
  actionTestTag: String? = null,
  onAction: (() -> Unit)? = null
) {
  TelemetryCard(modifier = modifier) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(vertical = 12.dp, horizontal = 8.dp),
      horizontalAlignment = Alignment.CenterHorizontally
    ) {
      Box(
        modifier = Modifier
          .size(52.dp)
          .clip(RoundedCornerShape(14.dp))
          .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)),
        contentAlignment = Alignment.Center
      ) {
        Icon(
          imageVector = icon,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(26.dp)
        )
      }
      Spacer(modifier = Modifier.height(12.dp))
      Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center
      )
      Spacer(modifier = Modifier.height(6.dp))
      Text(
        text = description,
        style = MaterialTheme.typography.bodyMedium,
        color = ConduitThemeExtras.colors.mutedText,
        textAlign = TextAlign.Center
      )
      if (actionLabel != null && onAction != null) {
        Spacer(modifier = Modifier.height(16.dp))
        Button(
          onClick = onAction,
          modifier = if (actionTestTag != null) Modifier.testTag(actionTestTag) else Modifier
        ) {
          Text(actionLabel)
        }
      }
    }
  }
}

@Composable
fun PhaseNoticeBanner(
  badge: String,
  message: String,
  modifier: Modifier = Modifier,
  tone: PillTone = PillTone.WARNING
) {
  val semantic = ConduitThemeExtras.colors
  val (bg, border, fg) = when (tone) {
    PillTone.WARNING -> Triple(
      semantic.warningContainer.copy(alpha = 0.55f),
      semantic.warning.copy(alpha = 0.35f),
      semantic.warning
    )
    PillTone.PRIMARY -> Triple(
      MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
      MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
      MaterialTheme.colorScheme.primary
    )
    PillTone.SUCCESS -> Triple(
      semantic.successContainer.copy(alpha = 0.55f),
      semantic.success.copy(alpha = 0.35f),
      semantic.success
    )
    PillTone.DANGER -> Triple(
      semantic.dangerContainer.copy(alpha = 0.55f),
      semantic.danger.copy(alpha = 0.35f),
      semantic.danger
    )
    PillTone.NEUTRAL -> Triple(
      MaterialTheme.colorScheme.surfaceVariant,
      semantic.cardBorder,
      semantic.mutedText
    )
  }

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    color = bg,
    border = BorderStroke(1.dp, border)
  ) {
    Row(
      modifier = Modifier.padding(12.dp),
      verticalAlignment = Alignment.Top,
      horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      StatusPill(text = badge, tone = tone)
      Text(
        text = message,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface
      )
    }
  }
}

@Composable
fun ConfirmActionDialog(
  title: String,
  message: String,
  confirmLabel: String,
  isDestructive: Boolean = true,
  confirmTestTag: String? = null,
  dismissTestTag: String? = null,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title, style = MaterialTheme.typography.headlineSmall) },
    text = { Text(message, style = MaterialTheme.typography.bodyMedium) },
    confirmButton = {
      Button(
        onClick = onConfirm,
        modifier = if (confirmTestTag != null) Modifier.testTag(confirmTestTag) else Modifier,
        colors = if (isDestructive) {
          ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError
          )
        } else {
          ButtonDefaults.buttonColors()
        }
      ) {
        Text(confirmLabel)
      }
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        modifier = if (dismissTestTag != null) Modifier.testTag(dismissTestTag) else Modifier
      ) {
        Text(stringResource(R.string.action_cancel))
      }
    }
  )
}

@Composable
fun ConduitKeyValueRow(
  label: String,
  value: String,
  modifier: Modifier = Modifier,
  valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
  Row(
    modifier = modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.Top
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodyMedium,
      color = ConduitThemeExtras.colors.mutedText
    )
    Spacer(modifier = Modifier.width(12.dp))
    Text(
      text = value,
      style = MaterialTheme.typography.labelSmall,
      color = valueColor,
      textAlign = TextAlign.End,
      maxLines = 3,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f)
    )
  }
}

@Composable
fun LoadingStatePanel(
  message: String? = null,
  modifier: Modifier = Modifier
) {
  val resolvedMessage = message ?: stringResource(R.string.status_loading)
  TelemetryCard(modifier = modifier) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
      androidx.compose.material3.CircularProgressIndicator(
        modifier = Modifier.size(22.dp),
        strokeWidth = 2.5.dp,
        color = MaterialTheme.colorScheme.primary
      )
      Text(
        text = resolvedMessage,
        style = MaterialTheme.typography.bodyMedium,
        color = ConduitThemeExtras.colors.mutedText
      )
    }
  }
}

@Composable
fun InlineErrorBanner(
  title: String,
  message: String,
  modifier: Modifier = Modifier,
  actionLabel: String? = null,
  onAction: (() -> Unit)? = null
) {
  val semantic = ConduitThemeExtras.colors
  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    color = semantic.dangerContainer.copy(alpha = 0.6f),
    border = BorderStroke(1.dp, semantic.danger.copy(alpha = 0.4f))
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = semantic.danger
      )
      Text(
        text = message,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface
      )
      if (actionLabel != null && onAction != null) {
        TextButton(onClick = onAction) {
          Text(actionLabel)
        }
      }
    }
  }
}
