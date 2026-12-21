package com.example.ui.screens.downloads

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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

@OptIn(ExperimentalMaterial3Api::class)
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
  val focusManager = LocalFocusManager.current
  var selectedTab by remember { mutableIntStateOf(0) } // 0 = t.me Link, 1 = Saved, 2 = Manual Note
  var linkText by remember { mutableStateOf("") }
  var linkInputError by remember { mutableStateOf<String?>(null) }
  var submitError by remember { mutableStateOf<String?>(null) }

  var manualName by remember { mutableStateOf("") }
  var manualRef by remember { mutableStateOf("") }
  var manualSizeMb by remember { mutableStateOf("") }
  var manualError by remember { mutableStateOf<String?>(null) }

  var priority by remember { mutableStateOf(DownloadPriority.NORMAL) }
  var chunks by remember { mutableFloatStateOf(defaultChunkLimit.coerceIn(1, 16).toFloat()) }
  var selectedSavedItem by remember { mutableStateOf<SavedMediaItem?>(null) }

  val semantic = ConduitThemeExtras.colors
  val isManualNote = selectedTab == 2

  LaunchedEffect(selectedTab) {
    submitError = null
    if (selectedTab == 1 && savedMediaState is SavedMediaState.Idle && activeAccount != null) {
      onLoadSavedMedia()
    }
  }

  val readyFile: ResolvedTelegramFile? = when (selectedTab) {
    0 -> (resolveState as? LinkResolveState.Resolved)?.file
    1 -> selectedSavedItem?.resolvedFile
    else -> null
  }

  val resolveLinkNow = {
    if (activeAccount == null) {
      linkInputError = "Sign in to a Telegram account in Accounts first."
    } else if (linkText.isBlank()) {
      linkInputError = "Paste a Telegram message link (https://t.me/...)."
    } else {
      linkInputError = null
      submitError = null
      focusManager.clearFocus()
      onResolveLink(linkText)
    }
  }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(
      usePlatformDefaultWidth = false,
      decorFitsSystemWindows = false
    )
  ) {
    Surface(
      modifier = Modifier
        .fillMaxSize()
        .testTag("add_download_modal_sheet"),
      color = MaterialTheme.colorScheme.background
    ) {
      Scaffold(
        modifier = Modifier
          .fillMaxSize()
          .statusBarsPadding()
          .navigationBarsPadding()
          .imePadding(),
        topBar = {
          TopAppBar(
            title = {
              Text(
                text = if (isManualNote) "Manual Queue Note" else "New Telegram Download",
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
            },
            navigationIcon = {
              IconButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("add_download_close_button")
              ) {
                Icon(Icons.Filled.Close, contentDescription = "Close")
              }
            },
            actions = {
              if (!isManualNote) {
                StatusPill(
                  text = if (activeAccount != null) "CONNECTED" else "SIGNED OUT",
                  tone = if (activeAccount != null) PillTone.SUCCESS else PillTone.WARNING,
                  modifier = Modifier.padding(end = 12.dp)
                )
              }
            },
            colors = TopAppBarDefaults.topAppBarColors(
              containerColor = MaterialTheme.colorScheme.surface
            )
          )
        },
        bottomBar = {
          Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
          ) {
            Box(
              modifier = Modifier.fillMaxWidth(),
              contentAlignment = Alignment.Center
            ) {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .widthIn(max = 600.dp)
                  .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                submitError?.let { msg ->
                  Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.danger
                  )
                }
                val speedLimit = 0
                if (isManualNote) {
                  Button(
                    onClick = {
                      if (manualName.isBlank()) {
                        manualError = "Enter a file name."
                      } else {
                        focusManager.clearFocus()
                        onQueueManualNote(
                          manualName.trim(),
                          manualRef.trim(),
                          manualSizeMb.trim(),
                          priority,
                          chunks.toInt(),
                          speedLimit
                        )
                      }
                    },
                    modifier = Modifier
                      .fillMaxWidth()
                      .heightIn(min = 48.dp)
                      .testTag("add_task_confirm")
                  ) {
                    Text("Save Note")
                  }
                } else {
                  Button(
                    onClick = {
                      val file = readyFile
                      if (file == null) {
                        submitError = if (selectedTab == 0) {
                          "Resolve a Telegram message link above before downloading."
                        } else {
                          "Select a file from Saved Messages above."
                        }
                      } else {
                        focusManager.clearFocus()
                        onQueueResolvedFile(file, priority, chunks.toInt(), speedLimit)
                      }
                    },
                    modifier = Modifier
                      .fillMaxWidth()
                      .heightIn(min = 48.dp)
                      .testTag("add_task_confirm")
                  ) {
                    Text("Download Now")
                  }
                }
              }
            }
          }
        }
      ) { innerPadding ->
        Box(
          modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding),
          contentAlignment = Alignment.TopCenter
        ) {
          LazyColumn(
            modifier = Modifier
              .fillMaxSize()
              .widthIn(max = 600.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
          ) {
            item {
              PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(
                  selected = selectedTab == 0,
                  onClick = { selectedTab = 0 },
                  text = { Text("t.me Link", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                  icon = { Icon(Icons.Filled.Link, contentDescription = null, modifier = Modifier.size(18.dp)) },
                  modifier = Modifier.testTag("download_tab_link")
                )
                Tab(
                  selected = selectedTab == 1,
                  onClick = { selectedTab = 1 },
                  text = { Text("Saved", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                  icon = { Icon(Icons.Filled.Bookmark, contentDescription = null, modifier = Modifier.size(18.dp)) },
                  modifier = Modifier.testTag("download_tab_saved")
                )
                Tab(
                  selected = selectedTab == 2,
                  onClick = { selectedTab = 2 },
                  text = { Text("Note", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                  icon = { Icon(Icons.Filled.EditNote, contentDescription = null, modifier = Modifier.size(18.dp)) },
                  modifier = Modifier.testTag("toggle_manual_queue_note")
                )
              }
            }

            if (!isManualNote && activeAccount == null) {
              item {
                Surface(
                  color = semantic.warningContainer,
                  shape = MaterialTheme.shapes.medium,
                  modifier = Modifier.fillMaxWidth()
                ) {
                  Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                  ) {
                    Icon(
                      Icons.Filled.ErrorOutline,
                      contentDescription = null,
                      tint = semantic.warning,
                      modifier = Modifier.size(20.dp)
                    )
                    Text(
                      text = "Sign in to a Telegram account in the Accounts tab to resolve links or browse Saved Messages.",
                      style = MaterialTheme.typography.bodySmall,
                      color = MaterialTheme.colorScheme.onSurface
                    )
                  }
                }
              }
            }

            when (selectedTab) {
              0 -> {
                item {
                  OutlinedTextField(
                    value = linkText,
                    onValueChange = {
                      linkText = it
                      linkInputError = null
                      submitError = null
                      if (resolveState !is LinkResolveState.Idle) onClearLinkPreview()
                    },
                    label = { Text("Telegram message link") },
                    placeholder = { Text("https://t.me/channel/1234") },
                    isError = linkInputError != null,
                    supportingText = linkInputError?.let { msg -> { Text(msg) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                      keyboardType = KeyboardType.Uri,
                      imeAction = ImeAction.Search
                    ),
                    keyboardActions = KeyboardActions(onSearch = { resolveLinkNow() }),
                    modifier = Modifier
                      .fillMaxWidth()
                      .testTag("resolve_link_input")
                  )
                }
                item {
                  OutlinedButton(
                    onClick = resolveLinkNow,
                    enabled = resolveState !is LinkResolveState.Loading,
                    modifier = Modifier
                      .fillMaxWidth()
                      .heightIn(min = 48.dp)
                      .testTag("resolve_link_button")
                  ) {
                    if (resolveState is LinkResolveState.Loading) {
                      CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                      Spacer(Modifier.width(8.dp))
                      Text("Resolving via TDLib…")
                    } else {
                      Icon(Icons.Filled.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                      Spacer(Modifier.width(8.dp))
                      Text("Resolve File Metadata")
                    }
                  }
                }
                when (resolveState) {
                  is LinkResolveState.Resolved -> {
                    item { ResolvedFilePreviewCard(file = resolveState.file) }
                  }
                  is LinkResolveState.Error -> {
                    item {
                      Text(
                        text = resolveState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.danger
                      )
                    }
                  }
                  else -> Unit
                }
              }

              1 -> {
                item {
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                  ) {
                    Text(
                      text = "Recent downloadable media",
                      style = MaterialTheme.typography.labelLarge,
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
                }

                when (savedMediaState) {
                  is SavedMediaState.Loading -> {
                    item {
                      Row(
                        modifier = Modifier
                          .fillMaxWidth()
                          .padding(vertical = 16.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                      ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Loading Saved Messages…", style = MaterialTheme.typography.bodyMedium)
                      }
                    }
                  }
                  is SavedMediaState.Error -> {
                    item {
                      Text(
                        text = savedMediaState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.danger
                      )
                    }
                  }
                  is SavedMediaState.Loaded -> {
                    if (savedMediaState.items.isEmpty()) {
                      item {
                        Text(
                          text = "No downloadable files found in your recent Saved Messages.",
                          style = MaterialTheme.typography.bodyMedium,
                          color = semantic.mutedText
                        )
                      }
                    } else {
                      items(savedMediaState.items, key = { it.messageId }) { item ->
                        val isSelected = selectedSavedItem?.messageId == item.messageId
                        Surface(
                          color = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer
                          } else {
                            MaterialTheme.colorScheme.surfaceVariant
                          },
                          shape = MaterialTheme.shapes.medium,
                          modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable {
                              selectedSavedItem = item
                              submitError = null
                            }
                            .testTag("saved_media_item_${item.messageId}")
                        ) {
                          Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                          ) {
                            Icon(
                              imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Filled.InsertDriveFile,
                              contentDescription = null,
                              tint = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else semantic.mutedText,
                              modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                              Text(
                                text = item.resolvedFile.fileName,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                              )
                              Text(
                                text = "${Formatters.formatBytes(item.resolvedFile.totalBytes)} · ${item.resolvedFile.mimeType}",
                                style = MonoDataStyle,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f) else semantic.mutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                              )
                            }
                          }
                        }
                      }
                    }
                  }
                  SavedMediaState.Idle -> {
                    item {
                      Text(
                        text = "Tap Refresh to fetch files from Saved Messages.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = semantic.mutedText
                      )
                    }
                  }
                }
              }

              else -> {
                item {
                  Text(
                    text = "Queue a metadata reminder without a resolved TDLib file. No bytes transfer until linked to a Telegram source.",
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.mutedText
                  )
                }
                item {
                  OutlinedTextField(
                    value = manualName,
                    onValueChange = { manualName = it; manualError = null },
                    label = { Text("File name *") },
                    singleLine = true,
                    isError = manualError != null,
                    supportingText = manualError?.let { msg -> { Text(msg) } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier
                      .fillMaxWidth()
                      .testTag("add_task_filename")
                  )
                }
                item {
                  OutlinedTextField(
                    value = manualRef,
                    onValueChange = { manualRef = it },
                    label = { Text("Source note or link") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth()
                  )
                }
                item {
                  OutlinedTextField(
                    value = manualSizeMb,
                    onValueChange = { manualSizeMb = it },
                    label = { Text("Expected size (MB)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                      keyboardType = KeyboardType.Decimal,
                      imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    modifier = Modifier.fillMaxWidth()
                  )
                }
              }
            }

            item {
              HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
              Text("Queue Options", style = MaterialTheme.typography.titleSmall)
              Spacer(Modifier.height(6.dp))
              LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(DownloadPriority.entries) { p ->
                  FilterChip(
                    selected = priority == p,
                    onClick = { priority = p },
                    label = { Text(p.label) }
                  )
                }
              }
              Spacer(Modifier.height(8.dp))
              Text(
                text = "Parallel chunks: ${chunks.toInt()}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
              )
              Slider(
                value = chunks,
                onValueChange = { chunks = it },
                valueRange = 1f..16f,
                steps = 14
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ResolvedFilePreviewCard(file: ResolvedTelegramFile) {
  val semantic = ConduitThemeExtras.colors
  Surface(
    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
    shape = MaterialTheme.shapes.medium,
    modifier = Modifier
      .fillMaxWidth()
      .testTag("resolved_file_preview")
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
          maxLines = 3,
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
