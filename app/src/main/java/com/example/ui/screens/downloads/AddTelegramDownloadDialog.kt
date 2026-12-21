package com.example.ui.screens.downloads

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.DownloadPriority
import com.example.domain.model.ResolvedTelegramFile
import com.example.domain.model.SavedMediaItem
import com.example.domain.model.TelegramAccountModel
import com.example.domain.util.Formatters
import com.example.ui.components.PillTone
import com.example.ui.components.StatusPill
import com.example.ui.theme.ConduitThemeExtras
import com.example.ui.theme.MonoDataStyle
import com.example.ui.viewmodel.LinkResolveState
import com.example.ui.viewmodel.SavedMediaState

@Composable
fun AddTelegramDownloadDialog(
  activeAccount: TelegramAccountModel?,
  resolveState: LinkResolveState,
  savedMediaState: SavedMediaState,
  defaultChunkLimit: Int,
  defaultSpeedLimitKbps: Int,
  onResolveLink: (String) -> Unit,
  onClearLinkPreview: () -> Unit,
  onLoadSavedMedia: () -> Unit,
  onQueueResolvedFile: (ResolvedTelegramFile, DownloadPriority, Int, Int) -> Unit,
  onQueueManualNote: (String, String, String, DownloadPriority, Int, Int) -> Unit,
  onDismiss: () -> Unit
) {
  var selectedTab by remember { mutableIntStateOf(0) }
  var linkText by remember { mutableStateOf("") }
  var showManualNote by remember { mutableStateOf(false) }

  var manualName by remember { mutableStateOf("") }
  var manualRef by remember { mutableStateOf("") }
  var manualSizeMb by remember { mutableStateOf("") }
  var manualError by remember { mutableStateOf<String?>(null) }

  var priority by remember { mutableStateOf(DownloadPriority.NORMAL) }
  var chunks by remember { mutableFloatStateOf(defaultChunkLimit.toFloat()) }
  var speedKbps by remember { mutableStateOf(if (defaultSpeedLimitKbps > 0) defaultSpeedLimitKbps.toString() else "") }
  var selectedSavedItem by remember { mutableStateOf<SavedMediaItem?>(null) }

  val semantic = ConduitThemeExtras.colors

  LaunchedEffect(selectedTab) {
    if (selectedTab == 1 && savedMediaState is SavedMediaState.Idle && activeAccount != null) {
      onLoadSavedMedia()
    }
  }

  val readyFile: ResolvedTelegramFile? = when (selectedTab) {
    0 -> (resolveState as? LinkResolveState.Resolved)?.file
    1 -> selectedSavedItem?.resolvedFile
    else -> null
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(
          text = if (showManualNote) "Manual Queue Note" else "New Telegram Download",
          style = MaterialTheme.typography.headlineSmall
        )
        if (!showManualNote) {
          StatusPill(
            text = if (activeAccount != null) "CONNECTED" else "SIGNED OUT",
            tone = if (activeAccount != null) PillTone.SUCCESS else PillTone.WARNING
          )
        }
      }
    },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 460.dp)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        if (showManualNote) {
          Text(
            text = "Queue a metadata reminder without a resolved TDLib file. No bytes transfer until linked to a Telegram source.",
            style = MaterialTheme.typography.bodySmall,
            color = semantic.mutedText
          )
          OutlinedTextField(
            value = manualName,
            onValueChange = { manualName = it; manualError = null },
            label = { Text("File name *") },
            singleLine = true,
            isError = manualError != null,
            supportingText = manualError?.let { msg -> { Text(msg) } },
            modifier = Modifier.fillMaxWidth().testTag("add_task_filename")
          )
          OutlinedTextField(
            value = manualRef,
            onValueChange = { manualRef = it },
            label = { Text("Source note or link") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
          )
          OutlinedTextField(
            value = manualSizeMb,
            onValueChange = { manualSizeMb = it },
            label = { Text("Expected size (MB)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth()
          )
        } else {
          PrimaryTabRow(selectedTabIndex = selectedTab) {
            Tab(
              selected = selectedTab == 0,
              onClick = { selectedTab = 0 },
              text = { Text("t.me Link") },
              icon = { Icon(Icons.Filled.Link, contentDescription = null, modifier = Modifier.size(18.dp)) },
              modifier = Modifier.testTag("download_tab_link")
            )
            Tab(
              selected = selectedTab == 1,
              onClick = { selectedTab = 1 },
              text = { Text("Saved") },
              icon = { Icon(Icons.Filled.Bookmark, contentDescription = null, modifier = Modifier.size(18.dp)) },
              modifier = Modifier.testTag("download_tab_saved")
            )
          }

          if (activeAccount == null) {
            Surface(
              color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
              shape = MaterialTheme.shapes.medium,
              modifier = Modifier.fillMaxWidth()
            ) {
              Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = semantic.warning, modifier = Modifier.size(20.dp))
                Text(
                  text = "Sign in to a Telegram account in the Accounts tab to resolve links or browse Saved Messages.",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurface
                )
              }
            }
          }

          if (selectedTab == 0) {
            OutlinedTextField(
              value = linkText,
              onValueChange = {
                linkText = it
                if (resolveState !is LinkResolveState.Idle) onClearLinkPreview()
              },
              label = { Text("Telegram message link") },
              placeholder = { Text("https://t.me/channel/1234") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("resolve_link_input")
            )
            OutlinedButton(
              onClick = { onResolveLink(linkText) },
              enabled = resolveState !is LinkResolveState.Loading && activeAccount != null && linkText.isNotBlank(),
              modifier = Modifier.fillMaxWidth().testTag("resolve_link_button")
            ) {
              if (resolveState is LinkResolveState.Loading) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Resolving via TDLib…")
              } else {
                Icon(Icons.Filled.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Resolve File Metadata")
              }
            }

            when (resolveState) {
              is LinkResolveState.Resolved -> {
                ResolvedFilePreviewCard(file = resolveState.file)
              }
              is LinkResolveState.Error -> {
                Text(
                  text = resolveState.message,
                  style = MaterialTheme.typography.bodySmall,
                  color = semantic.danger
                )
              }
              else -> Unit
            }
          } else {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(
                text = "Recent downloadable media",
                style = MaterialTheme.typography.labelMedium,
                color = semantic.mutedText
              )
              IconButton(
                onClick = onLoadSavedMedia,
                enabled = activeAccount != null && savedMediaState !is SavedMediaState.Loading,
                modifier = Modifier.testTag("saved_media_refresh")
              ) {
                Icon(Icons.Filled.Refresh, contentDescription = "Refresh Saved Messages")
              }
            }

            when (savedMediaState) {
              is SavedMediaState.Loading -> {
                Row(
                  modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                  horizontalArrangement = Arrangement.Center,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                  Spacer(Modifier.width(10.dp))
                  Text("Loading Saved Messages…", style = MaterialTheme.typography.bodySmall)
                }
              }
              is SavedMediaState.Error -> {
                Text(
                  text = savedMediaState.message,
                  style = MaterialTheme.typography.bodySmall,
                  color = semantic.danger
                )
              }
              is SavedMediaState.Loaded -> {
                if (savedMediaState.items.isEmpty()) {
                  Text(
                    text = "No downloadable files found in your recent Saved Messages.",
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.mutedText
                  )
                } else {
                  LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                  ) {
                    items(savedMediaState.items, key = { it.messageId }) { item ->
                      val isSelected = selectedSavedItem?.messageId == item.messageId
                      Surface(
                        color = if (isSelected) {
                          MaterialTheme.colorScheme.primaryContainer
                        } else {
                          MaterialTheme.colorScheme.surfaceVariant
                        },
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                          .fillMaxWidth()
                          .clickable { selectedSavedItem = item }
                          .testTag("saved_media_item_${item.messageId}")
                      ) {
                        Row(
                          modifier = Modifier.padding(10.dp),
                          verticalAlignment = Alignment.CenterVertically,
                          horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                          Icon(
                            imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Filled.InsertDriveFile,
                            contentDescription = null,
                            tint = if (isSelected) MaterialTheme.colorScheme.primary else semantic.mutedText,
                            modifier = Modifier.size(18.dp)
                          )
                          Column(modifier = Modifier.weight(1f)) {
                            Text(
                              text = item.resolvedFile.fileName,
                              style = MaterialTheme.typography.labelLarge,
                              maxLines = 1,
                              overflow = TextOverflow.Ellipsis
                            )
                            Text(
                              text = "${Formatters.formatBytes(item.resolvedFile.totalBytes)} · ${item.resolvedFile.mimeType}",
                              style = MonoDataStyle,
                              color = semantic.mutedText,
                              maxLines = 1,
                              overflow = TextOverflow.Ellipsis
                            )
                          }
                        }
                      }
                    }
                  }
                }
              }
              SavedMediaState.Idle -> {
                Text(
                  text = "Tap Refresh to fetch files from Saved Messages.",
                  style = MaterialTheme.typography.bodySmall,
                  color = semantic.mutedText
                )
              }
            }
          }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))

        Text("Priority", style = MaterialTheme.typography.labelMedium)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(DownloadPriority.entries) { p ->
            FilterChip(
              selected = priority == p,
              onClick = { priority = p },
              label = { Text(p.label) }
            )
          }
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              "Parallel chunks: ${chunks.toInt()}",
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
            Slider(
              value = chunks,
              onValueChange = { chunks = it },
              valueRange = 1f..16f,
              steps = 14
            )
          }
          OutlinedTextField(
            value = "Off",
            onValueChange = {},
            enabled = false,
            label = { Text("Cap (N/A)") },
            singleLine = true,
            modifier = Modifier.width(104.dp)
          )
        }
        Text(
          "Speed caps are disabled in single-copy TDLib mode.",
          style = MaterialTheme.typography.bodySmall,
          color = semantic.mutedText
        )

        TextButton(
          onClick = { showManualNote = !showManualNote },
          modifier = Modifier.testTag("toggle_manual_queue_note")
        ) {
          Text(if (showManualNote) "Back to Telegram source picker" else "Need a metadata-only note instead?")
        }
      }
    },
    confirmButton = {
      val speedLimit = 0
      if (showManualNote) {
        Button(
          onClick = {
            if (manualName.isBlank()) {
              manualError = "Enter a file name"
            } else {
              onQueueManualNote(manualName, manualRef, manualSizeMb, priority, chunks.toInt(), speedLimit)
            }
          },
          modifier = Modifier.testTag("add_task_confirm")
        ) {
          Text("Save Note")
        }
      } else {
        Button(
          onClick = {
            readyFile?.let { onQueueResolvedFile(it, priority, chunks.toInt(), speedLimit) }
          },
          enabled = readyFile != null,
          modifier = Modifier.testTag("add_task_confirm")
        ) {
          Text("Download Now")
        }
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    }
  )
}

@Composable
private fun ResolvedFilePreviewCard(file: ResolvedTelegramFile) {
  val semantic = ConduitThemeExtras.colors
  Surface(
    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
    shape = MaterialTheme.shapes.medium,
    modifier = Modifier.fillMaxWidth().testTag("resolved_file_preview")
  ) {
    Row(
      modifier = Modifier.padding(12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      Icon(
        imageVector = Icons.Filled.CheckCircle,
        contentDescription = null,
        tint = semantic.success,
        modifier = Modifier.size(20.dp)
      )
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = file.fileName,
          style = MaterialTheme.typography.titleSmall,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
          text = "${Formatters.formatBytes(file.totalBytes)} · ${file.mimeType}",
          style = MonoDataStyle,
          color = semantic.mutedText
        )
      }
    }
  }
}
