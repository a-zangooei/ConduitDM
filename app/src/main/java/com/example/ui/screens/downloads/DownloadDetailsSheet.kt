package com.example.ui.screens.downloads

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.DownloadChunkModel
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.model.TelegramAccountModel
import com.example.domain.model.TransferMetrics
import com.example.domain.util.DownloadProgressCalculator
import com.example.domain.util.Formatters
import com.example.ui.components.ConduitKeyValueRow
import com.example.ui.components.PillTone
import com.example.ui.components.StatusPill
import com.example.ui.theme.ConduitThemeExtras
import com.example.ui.theme.MonoDataStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadDetailsSheet(
  task: DownloadTaskModel,
  metrics: TransferMetrics?,
  chunks: List<DownloadChunkModel>,
  account: TelegramAccountModel?,
  maxChunkCeiling: Int,
  onApplySpeedLimit: (Int) -> Unit,
  onApplyChunkLimit: (Int) -> Unit,
  onDismiss: () -> Unit
) {
  val semantic = ConduitThemeExtras.colors
  var chunkSlider by remember(task.id, task.chunkLimit) {
    mutableFloatStateOf(task.chunkLimit.coerceIn(1, maxChunkCeiling.coerceAtLeast(1)).toFloat())
  }

  val currentBps = metrics?.bytesPerSecond ?: task.bytesPerSecond
  val averageBps = metrics?.averageBytesPerSecond ?: task.averageBytesPerSecond
  val progressState = remember(task, metrics) {
    DownloadProgressCalculator.computeTaskProgress(task, metrics)
  }
  val doneChunks = metrics?.chunksCompleted ?: chunks.count { it.isComplete }
  val totalChunks = metrics?.chunksTotal ?: chunks.size

  val statusTone = when (task.status) {
    DownloadStatus.COMPLETED -> PillTone.SUCCESS
    DownloadStatus.ACTIVE, DownloadStatus.VERIFYING -> PillTone.PRIMARY
    DownloadStatus.PAUSED -> PillTone.WARNING
    DownloadStatus.FAILED, DownloadStatus.CANCELLED -> PillTone.DANGER
    DownloadStatus.QUEUED, DownloadStatus.PREPARING -> PillTone.NEUTRAL
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .imePadding()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(task.fileName, style = MaterialTheme.typography.titleLarge)
          Spacer(Modifier.height(4.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusPill(text = task.category.label, tone = PillTone.NEUTRAL)
            StatusPill(text = task.status.label, tone = statusTone)
            if (metrics?.isAgeBoosted == true) {
              StatusPill(text = stringResource(R.string.downloads_detail_age_boosted), tone = PillTone.WARNING)
            }
          }
        }
      }

      if (progressState.isIndeterminate || progressState.progressFraction == null) {
        LinearProgressIndicator(
          modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(999.dp))
            .testTag("detail_progress_bar"),
          strokeCap = StrokeCap.Round
        )
      } else {
        LinearProgressIndicator(
          progress = { progressState.progressFraction },
          modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(999.dp))
            .testTag("detail_progress_bar"),
          strokeCap = StrokeCap.Round
        )
      }

      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ConduitKeyValueRow(
          stringResource(R.string.downloads_detail_progress),
          DownloadProgressCalculator.formatProgressSummary(progressState)
        )
        ConduitKeyValueRow(
          stringResource(R.string.downloads_detail_speed),
          if (task.status == DownloadStatus.ACTIVE) Formatters.formatBytesPerSecond(currentBps) else "0 B/s"
        )
        ConduitKeyValueRow(
          stringResource(R.string.downloads_detail_avg_speed),
          Formatters.formatBytesPerSecond(averageBps)
        )
        ConduitKeyValueRow(
          stringResource(R.string.downloads_detail_remaining),
          if (task.status == DownloadStatus.ACTIVE && !progressState.isIndeterminate) {
            Formatters.formatEta(metrics?.etaSeconds)
          } else {
            "--"
          }
        )
        ConduitKeyValueRow(
          stringResource(R.string.downloads_detail_priority),
          if (metrics?.isAgeBoosted == true) {
            stringResource(R.string.downloads_detail_boosted_suffix, task.priority.label, metrics.effectivePriorityScore)
          } else {
            task.priority.label
          }
        )
        ConduitKeyValueRow(stringResource(R.string.downloads_detail_queue_pos), "#${task.queueOrder}")
        ConduitKeyValueRow(stringResource(R.string.downloads_detail_retries), "${task.retryCount} / ${task.maxRetries}")
        if (totalChunks > 0) {
          ConduitKeyValueRow(
            stringResource(R.string.downloads_detail_chunks),
            stringResource(R.string.downloads_detail_chunks_value, doneChunks, totalChunks)
          )
        }
        ConduitKeyValueRow(
          stringResource(R.string.downloads_detail_account),
          account?.let { a -> a.displayName?.takeIf { it.isNotBlank() } ?: a.label }
            ?: stringResource(R.string.downloads_detail_unlinked)
        )
        if (task.sourceReference.isNotBlank()) {
          ConduitKeyValueRow(stringResource(R.string.downloads_detail_source), task.sourceReference)
        }
        if (task.chatId != null && task.messageId != null) {
          ConduitKeyValueRow(
            stringResource(R.string.downloads_detail_tg_ref),
            stringResource(R.string.downloads_detail_tg_ref_value, task.chatId, task.messageId)
          )
        }
        ConduitKeyValueRow(stringResource(R.string.downloads_detail_mime), task.mimeType)
        ConduitKeyValueRow(
          stringResource(R.string.downloads_detail_destination),
          "Download/ConduitDM/${task.destinationRelativePath.ifBlank { task.fileName }}"
        )
      }

      if (!task.sha256Checksum.isNullOrBlank()) {
        HorizontalDivider()
        Text(stringResource(R.string.downloads_detail_checksum_title), style = MaterialTheme.typography.titleSmall)
        Text(
          text = task.sha256Checksum,
          style = MonoDataStyle,
          color = semantic.success
        )
        Text(
          text = task.integrityNote ?: stringResource(R.string.downloads_detail_checksum_note),
          style = MaterialTheme.typography.bodySmall,
          color = semantic.mutedText
        )
      }

      if (task.status != DownloadStatus.COMPLETED && task.status != DownloadStatus.CANCELLED) {
        HorizontalDivider()
        Text(stringResource(R.string.downloads_detail_concurrency_title), style = MaterialTheme.typography.titleSmall)
        val ceiling = maxChunkCeiling.coerceAtLeast(1)
        Text(
          text = stringResource(R.string.downloads_detail_per_task_chunks, chunkSlider.toInt(), ceiling),
          style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
          color = semantic.mutedText
        )
        Slider(
          value = chunkSlider,
          onValueChange = { chunkSlider = it },
          valueRange = 1f..ceiling.toFloat(),
          steps = (ceiling - 2).coerceAtLeast(0),
          enabled = ceiling > 1
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.End
        ) {
          OutlinedButton(
            onClick = { onApplyChunkLimit(chunkSlider.toInt()) },
            modifier = Modifier
              .heightIn(min = 48.dp)
              .testTag("detail_apply_chunks_button")
          ) {
            Text(stringResource(R.string.downloads_detail_update_chunks))
          }
        }
      }

      Spacer(Modifier.height(4.dp))
      Button(
        onClick = onDismiss,
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 48.dp)
          .testTag("detail_close_button")
      ) {
        Text(stringResource(R.string.action_close))
      }
      Spacer(Modifier.height(8.dp))
    }
  }
}
