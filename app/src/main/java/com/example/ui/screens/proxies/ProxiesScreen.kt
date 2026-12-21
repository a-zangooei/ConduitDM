package com.example.ui.screens.proxies

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.model.ParsedProxyConfig
import com.example.domain.model.ProxyCategory
import com.example.domain.model.ProxyFailoverPhase
import com.example.domain.model.ProxyFailoverState
import com.example.domain.model.ProxyFailureKind
import com.example.domain.model.ProxyHealthStatus
import com.example.domain.model.ProxyProfileModel
import com.example.domain.model.ProxySelectionStrategy
import com.example.domain.model.ProxySourceType
import com.example.domain.model.TunnelState
import com.example.domain.model.TunnelVerificationStatus
import com.example.domain.util.Formatters
import com.example.ui.components.ConfirmActionDialog
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.PillTone
import com.example.ui.components.StatusPill
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.ConduitThemeExtras
import com.example.ui.theme.MonoDataStyle
import com.example.ui.viewmodel.ProxiesViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProxiesScreen(
  viewModel: ProxiesViewModel,
  onMessage: (String) -> Unit,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  val resources = LocalResources.current
  val clipboard = LocalClipboardManager.current
  val scope = rememberCoroutineScope()

  val allProxies by viewModel.proxies.collectAsStateWithLifecycle()
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val testingIds by viewModel.testingIds.collectAsStateWithLifecycle()
  val tunnelReadiness by viewModel.tunnelReadiness.collectAsStateWithLifecycle()
  val tunnelState by viewModel.tunnelState.collectAsStateWithLifecycle()
  val failoverState by viewModel.failoverState.collectAsStateWithLifecycle()
  val subItems by viewModel.subscriptionPreview.collectAsStateWithLifecycle()
  val subLoading by viewModel.subscriptionLoading.collectAsStateWithLifecycle()
  val subError by viewModel.subscriptionError.collectAsStateWithLifecycle()

  val allGroupFilter = stringResource(R.string.proxies_group_all)
  val defaultGroupName = stringResource(R.string.proxies_group_default)
  val importedGroupName = stringResource(R.string.proxies_group_imported)

  var activeTab by remember { mutableIntStateOf(0) }
  var searchQuery by remember { mutableStateOf("") }
  var selectedGroup by remember { mutableStateOf(allGroupFilter) }

  var showAddEditDialog by remember { mutableStateOf(false) }
  var editingProxy by remember { mutableStateOf<ProxyProfileModel?>(null) }
  var editingConfig by remember { mutableStateOf<ParsedProxyConfig?>(null) }
  var showImportDialog by remember { mutableStateOf(false) }
  var showDnsDialog by remember { mutableStateOf(false) }
  var historyTarget by remember { mutableStateOf<ProxyProfileModel?>(null) }
  var exportTarget by remember { mutableStateOf<ProxyProfileModel?>(null) }
  var pendingDelete by remember { mutableStateOf<ProxyProfileModel?>(null) }
  var pendingTunnelProfile by remember { mutableStateOf<ProxyProfileModel?>(null) }
  var pendingImportGroup by remember { mutableStateOf(importedGroupName) }

  val vpnConsentLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.StartActivityForResult()
  ) { result ->
    val target = pendingTunnelProfile
    pendingTunnelProfile = null
    if (result.resultCode == Activity.RESULT_OK && target != null) {
      viewModel.startTunnel(target) { startRes ->
        startRes.onSuccess { onMessage(resources.getString(R.string.proxies_starting_tunnel, target.label)) }
          .onFailure { err -> onMessage(err.message ?: resources.getString(R.string.proxies_msg_tunnel_failed)) }
      }
    } else if (target != null) {
      onMessage(resources.getString(R.string.proxies_msg_vpn_declined))
    }
  }

  val qrPhotoPicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.PickVisualMedia()
  ) { uri ->
    if (uri != null) {
      viewModel.importFromQrImage(context, uri, pendingImportGroup) { res ->
        res.onSuccess { msg ->
          showImportDialog = false
          onMessage(msg)
        }.onFailure { err ->
          onMessage(err.message ?: resources.getString(R.string.proxies_msg_qr_failed))
        }
      }
    }
  }

  val configFilePicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument()
  ) { uri ->
    if (uri != null) {
      scope.launch {
        val text = withContext(Dispatchers.IO) {
          runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
          }.getOrDefault("")
        }
        if (text.isBlank()) {
          onMessage(resources.getString(R.string.proxies_msg_file_empty))
        } else {
          viewModel.importFromRaw(text, ProxySourceType.FILE_IMPORT, pendingImportGroup) { res ->
            res.onSuccess { msg ->
              showImportDialog = false
              onMessage(msg)
            }.onFailure { err ->
              onMessage(err.message ?: resources.getString(R.string.proxies_msg_config_invalid))
            }
          }
        }
      }
    }
  }

  val category = if (activeTab == 0) ProxyCategory.TELEGRAM_PROXY else ProxyCategory.TUNNEL
  val categoryProxies = remember(allProxies, category) { allProxies.filter { it.category == category } }
  val availableGroups = remember(categoryProxies, allGroupFilter, defaultGroupName) {
    listOf(allGroupFilter) + categoryProxies.map { it.groupName.ifBlank { defaultGroupName } }.distinct().sorted()
  }
  val filtered = remember(categoryProxies, selectedGroup, searchQuery, allGroupFilter) {
    val q = searchQuery.trim().lowercase()
    categoryProxies.filter { p ->
      val groupOk = selectedGroup == allGroupFilter || p.groupName.equals(selectedGroup, ignoreCase = true)
      val searchOk = q.isEmpty() ||
        p.label.lowercase().contains(q) ||
        p.host.lowercase().contains(q) ||
        p.protocol.label.lowercase().contains(q) ||
        p.groupName.lowercase().contains(q)
      groupOk && searchOk
    }
  }

  val requestTunnelStart: (ProxyProfileModel) -> Unit = { profile ->
    val consent = viewModel.prepareVpnIntent()
    if (consent != null) {
      pendingTunnelProfile = profile
      vpnConsentLauncher.launch(consent)
    } else {
      viewModel.startTunnel(profile) { res ->
        res.onSuccess { onMessage(resources.getString(R.string.proxies_starting_tunnel, profile.label)) }
          .onFailure { err -> onMessage(err.message ?: resources.getString(R.string.proxies_msg_tunnel_failed)) }
      }
    }
  }

  Scaffold(
    modifier = modifier.fillMaxSize(),
    floatingActionButton = {
      FloatingActionButton(
        onClick = {
          editingProxy = null
          editingConfig = null
          showAddEditDialog = true
        },
        modifier = Modifier.testTag("proxies_add_fab")
      ) {
        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.proxies_cd_add))
      }
    }
  ) { innerPadding ->
    Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
      PrimaryTabRow(selectedTabIndex = activeTab) {
        Tab(
          selected = activeTab == 0,
          onClick = { activeTab = 0; selectedGroup = allGroupFilter },
          text = { Text(stringResource(R.string.proxies_tab_telegram)) },
          modifier = Modifier.testTag("proxies_tab_telegram")
        )
        Tab(
          selected = activeTab == 1,
          onClick = { activeTab = 1; selectedGroup = allGroupFilter },
          text = { Text(stringResource(R.string.proxies_tab_tunnels)) },
          modifier = Modifier.testTag("proxies_tab_tunnels")
        )
      }

      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 88.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        // Live intelligent route & failover banner
        item {
          IntelligentFailoverBanner(
            failoverState = failoverState,
            autoFailoverEnabled = settings.autoFailoverProxy,
            strategy = settings.proxySelectionStrategy,
            canRotate = allProxies.any { it.isEnabled },
            onRotateNow = {
              viewModel.rotateNow { res ->
                res.onSuccess { onMessage(it) }
                  .onFailure { err -> onMessage(err.message ?: resources.getString(R.string.proxies_msg_rotation_failed)) }
              }
            },
            onSelectStrategy = viewModel::updateSelectionStrategy,
            onToggleAutoFailover = viewModel::toggleAutoFailover
          )
        }

        if (category == ProxyCategory.TUNNEL) {
          item {
            TunnelLiveBanner(
              tunnelState = tunnelState,
              verificationStatus = if (failoverState.activeCategory == ProxyCategory.TUNNEL) {
                failoverState.verificationStatus
              } else {
                TunnelVerificationStatus.UNVERIFIED
              },
              readinessPhase = tunnelReadiness.phaseLabel,
              ipv6Enabled = settings.tunnelIpv6Enabled,
              dnsSummary = listOf(settings.tunnelPrimaryDns, settings.tunnelFallbackDns)
                .filter { it.isNotBlank() }.joinToString(", "),
              onStop = { viewModel.stopTunnel { onMessage(resources.getString(R.string.proxies_msg_tunnel_stopped)) } },
              onOpenDns = { showDnsDialog = true }
            )
          }
        }

        // Actions row
        item {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            OutlinedButton(
              onClick = { showImportDialog = true },
              modifier = Modifier.weight(1f).testTag("proxies_import_uri_button")
            ) {
              Icon(Icons.Filled.Link, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(stringResource(R.string.action_import), maxLines = 1)
            }
            if (category == ProxyCategory.TELEGRAM_PROXY) {
              OutlinedButton(
                onClick = {
                  viewModel.testAllTelegramProxies()
                  onMessage(resources.getString(R.string.proxies_msg_checking_all))
                },
                enabled = categoryProxies.isNotEmpty(),
                modifier = Modifier.weight(1f).testTag("proxies_test_all_button")
              ) {
                Icon(Icons.Filled.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.proxies_test_all), maxLines = 1)
              }
            } else {
              OutlinedButton(
                onClick = { showDnsDialog = true },
                modifier = Modifier.weight(1f).testTag("proxies_dns_settings_button")
              ) {
                Icon(Icons.Filled.Dns, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.proxies_dns_ipv6), maxLines = 1)
              }
            }
          }
        }

        // Search & Group filter chips
        if (categoryProxies.isNotEmpty()) {
          item {
            OutlinedTextField(
              value = searchQuery,
              onValueChange = { searchQuery = it },
              placeholder = { Text(stringResource(R.string.proxies_search_placeholder)) },
              leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("proxies_search_input")
            )
          }
          if (availableGroups.size > 2) {
            item {
              LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(availableGroups) { grp ->
                  FilterChip(
                    selected = selectedGroup == grp,
                    onClick = { selectedGroup = grp },
                    label = { Text(grp) }
                  )
                }
              }
            }
          }
        }

        if (filtered.isEmpty()) {
          item {
            EmptyStatePanel(
              icon = if (category == ProxyCategory.TELEGRAM_PROXY) Icons.Filled.Lan else Icons.Filled.VpnLock,
              title = if (categoryProxies.isEmpty()) {
                if (category == ProxyCategory.TELEGRAM_PROXY) stringResource(R.string.proxies_empty_tg_title)
                else stringResource(R.string.proxies_empty_tunnel_title)
              } else {
                stringResource(R.string.proxies_empty_filtered_title)
              },
              description = if (category == ProxyCategory.TELEGRAM_PROXY) {
                stringResource(R.string.proxies_empty_tg_desc)
              } else {
                stringResource(R.string.proxies_empty_tunnel_desc)
              },
              actionLabel = stringResource(R.string.proxies_add_manual),
              onAction = {
                editingProxy = null
                editingConfig = null
                showAddEditDialog = true
              }
            )
          }
        } else {
          items(filtered, key = { it.id }) { proxy ->
            val isConnectedHere = tunnelState is TunnelState.Connected &&
              (tunnelState as TunnelState.Connected).profileId == proxy.id
            val isStartingHere = tunnelState is TunnelState.Starting &&
              (tunnelState as TunnelState.Starting).profileId == proxy.id

            ProxyProfileCard(
              proxy = proxy,
              isTesting = testingIds.contains(proxy.id),
              isActiveRoute = failoverState.activeProxyId == proxy.id,
              isTunnelConnected = isConnectedHere,
              isTunnelStarting = isStartingHere,
              verificationStatus = if (failoverState.activeProxyId == proxy.id) failoverState.verificationStatus else null,
              onTest = { viewModel.testProxy(proxy) },
              onToggle = { enabled -> viewModel.toggleEnabled(proxy, enabled, onMessage) },
              onStartTunnel = { requestTunnelStart(proxy) },
              onStopTunnel = { viewModel.stopTunnel { onMessage(resources.getString(R.string.proxies_msg_tunnel_stopped)) } },
              onEdit = {
                editingProxy = proxy
                editingConfig = viewModel.decodeProfileForEdit(proxy)
                showAddEditDialog = true
              },
              onHistory = { historyTarget = proxy },
              onDuplicate = { viewModel.duplicateProxy(proxy, onMessage) },
              onExport = { exportTarget = proxy },
              onMoveUp = { viewModel.movePriority(proxy, -10) },
              onMoveDown = { viewModel.movePriority(proxy, 10) },
              onDelete = { pendingDelete = proxy }
            )
          }
        }
      }
    }
  }

  if (showAddEditDialog) {
    AddEditProxyDialog(
      category = editingProxy?.category ?: category,
      editingId = editingProxy?.id ?: 0L,
      initialConfig = editingConfig,
      initialPriority = editingProxy?.failoverPriority ?: ((allProxies.maxOfOrNull { it.failoverPriority } ?: 0) + 10),
      onDismiss = {
        showAddEditDialog = false
        editingProxy = null
        editingConfig = null
      },
      onSave = { id, cfg, prio ->
        viewModel.saveConfig(id, cfg, prio) { res ->
          res.onSuccess {
            showAddEditDialog = false
            editingProxy = null
            editingConfig = null
            onMessage(
              resources.getString(
                if (id > 0L) R.string.proxies_msg_profile_updated else R.string.proxies_msg_profile_saved
              )
            )
          }.onFailure { err ->
            onMessage(err.message ?: resources.getString(R.string.proxies_msg_profile_invalid))
          }
        }
      }
    )
  }

  if (showImportDialog) {
    ImportProxyDialog(
      subscriptionItems = subItems,
      subscriptionLoading = subLoading,
      subscriptionError = subError,
      onDismiss = {
        showImportDialog = false
        viewModel.clearSubscriptionPreview()
      },
      onReadClipboard = { clipboard.getText()?.text.orEmpty() },
      onPickQrImage = { grp ->
        pendingImportGroup = grp.ifBlank { importedGroupName }
        qrPhotoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
      },
      onPickConfigFile = { grp ->
        pendingImportGroup = grp.ifBlank { importedGroupName }
        configFilePicker.launch(arrayOf("application/json", "text/plain", "*/*"))
      },
      onImportRaw = { raw, src, grp ->
        viewModel.importFromRaw(raw, src, grp) { res ->
          res.onSuccess { msg ->
            showImportDialog = false
            onMessage(msg)
          }.onFailure { err ->
            onMessage(err.message ?: resources.getString(R.string.proxies_msg_import_failed))
          }
        }
      },
      onFetchSubscription = { url -> viewModel.fetchSubscription(url) },
      onToggleSubItem = { id -> viewModel.toggleSubscriptionItem(id) },
      onCommitSubscription = { grp ->
        viewModel.commitSelectedSubscriptionItems(grp) { res ->
          res.onSuccess { msg ->
            showImportDialog = false
            onMessage(msg)
          }.onFailure { err ->
            onMessage(err.message ?: resources.getString(R.string.proxies_msg_sub_import_failed))
          }
        }
      }
    )
  }

  exportTarget?.let { target ->
    ExportProxyDialog(
      label = target.label,
      onGenerate = { mode -> viewModel.exportProxy(target, mode) },
      onCopy = { text ->
        clipboard.setText(AnnotatedString(text))
        exportTarget = null
        onMessage(resources.getString(R.string.proxies_msg_copied))
      },
      onDismiss = { exportTarget = null }
    )
  }

  if (showDnsDialog) {
    TunnelNetworkDialog(
      settings = settings,
      onDismiss = { showDnsDialog = false },
      onSave = { ipv6, primary, fallback, mtu ->
        viewModel.saveTunnelNetworkSettings(ipv6, primary, fallback, mtu) { res ->
          res.onSuccess {
            showDnsDialog = false
            onMessage(resources.getString(R.string.proxies_msg_dns_saved))
          }.onFailure { err ->
            onMessage(err.message ?: resources.getString(R.string.proxies_msg_dns_invalid))
          }
        }
      }
    )
  }

  pendingDelete?.let { proxy ->
    ConfirmActionDialog(
      title = stringResource(R.string.proxies_delete_title),
      message = stringResource(R.string.proxies_delete_message, proxy.label, proxy.host, proxy.port),
      confirmLabel = stringResource(R.string.action_delete),
      onConfirm = {
        viewModel.deleteProxy(proxy)
        pendingDelete = null
        onMessage(resources.getString(R.string.proxies_msg_profile_deleted))
      },
      onDismiss = { pendingDelete = null }
    )
  }

  historyTarget?.let { target ->
    val events by viewModel.healthEventsForProxy(target.id).collectAsStateWithLifecycle(initialValue = emptyList())
    ProxyHealthHistoryDialog(
      proxy = target,
      events = events,
      onClearHistory = {
        viewModel.clearHealthHistory(target.id)
        onMessage(resources.getString(R.string.proxies_msg_history_cleared, target.label))
      },
      onDismiss = { historyTarget = null }
    )
  }
}

@Composable
private fun IntelligentFailoverBanner(
  failoverState: ProxyFailoverState,
  autoFailoverEnabled: Boolean,
  strategy: ProxySelectionStrategy,
  canRotate: Boolean,
  onRotateNow: () -> Unit,
  onSelectStrategy: (ProxySelectionStrategy) -> Unit,
  onToggleAutoFailover: (Boolean) -> Unit
) {
  val semantic = ConduitThemeExtras.colors
  val tone = when (failoverState.phase) {
    ProxyFailoverPhase.ACTIVE_VERIFIED -> PillTone.SUCCESS
    ProxyFailoverPhase.ACTIVE_REACHABLE_ONLY,
    ProxyFailoverPhase.HOLDING_TRANSFERS,
    ProxyFailoverPhase.SWITCHING,
    ProxyFailoverPhase.VERIFYING_TELEGRAM -> PillTone.WARNING
    ProxyFailoverPhase.EXHAUSTED -> PillTone.DANGER
    ProxyFailoverPhase.IDLE -> PillTone.PRIMARY
  }
  TelemetryCard {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.weight(1f)
      ) {
        StatusPill(text = failoverState.phase.label, tone = tone, showDot = true)
        if (failoverState.activeProxyId != null) {
          val verifyTone = when {
            failoverState.telegramVerified -> PillTone.SUCCESS
            failoverState.verificationStatus == TunnelVerificationStatus.TELEGRAM_UNREACHABLE ||
              failoverState.verificationStatus == TunnelVerificationStatus.TIMED_OUT ||
              failoverState.verificationStatus == TunnelVerificationStatus.FAILED -> PillTone.DANGER
            else -> PillTone.WARNING
          }
          val verifyText = when {
            failoverState.activeCategory == ProxyCategory.TUNNEL ->
              failoverState.verificationStatus.label
            failoverState.telegramVerified -> stringResource(R.string.status_telegram_verified)
            failoverState.reachabilityOk -> stringResource(R.string.status_proxy_reachable)
            else -> stringResource(R.string.status_not_checked)
          }
          StatusPill(
            text = verifyText,
            tone = verifyTone
          )
        }
      }
      OutlinedButton(
        onClick = onRotateNow,
        enabled = canRotate && failoverState.phase != ProxyFailoverPhase.SWITCHING,
        modifier = Modifier.testTag("proxies_rotate_now_button")
      ) {
        Icon(Icons.Filled.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(stringResource(R.string.action_rotate), maxLines = 1)
      }
    }
    Spacer(modifier = Modifier.height(6.dp))
    val switchSuffix = if (failoverState.rotationCount > 0) {
      " · " + pluralStringResource(
        R.plurals.proxies_rotation_switches,
        failoverState.rotationCount,
        failoverState.rotationCount
      )
    } else ""
    val latencySuffix = failoverState.smoothedLatencyMs?.let {
      stringResource(R.string.proxies_avg_latency_suffix, it)
    }.orEmpty()
    val routeLine = if (failoverState.activeProxyLabel != null) {
      stringResource(R.string.proxies_active_route_line, failoverState.activeProxyLabel) +
        latencySuffix +
        switchSuffix
    } else {
      stringResource(R.string.proxies_direct_mode)
    }
    Text(
      text = routeLine,
      style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
      color = MaterialTheme.colorScheme.onSurface
    )
    if (!failoverState.lastError.isNullOrBlank()) {
      Spacer(modifier = Modifier.height(2.dp))
      Text(failoverState.lastError, style = MaterialTheme.typography.labelSmall, color = semantic.danger)
    } else if (!failoverState.lastRotationReason.isNullOrBlank()) {
      Spacer(modifier = Modifier.height(2.dp))
      Text(
        text = stringResource(R.string.proxies_last_switch, failoverState.lastRotationReason),
        style = MaterialTheme.typography.labelSmall,
        color = semantic.mutedText
      )
    }
    Spacer(modifier = Modifier.height(8.dp))
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      item {
        FilterChip(
          selected = autoFailoverEnabled,
          onClick = { onToggleAutoFailover(!autoFailoverEnabled) },
          label = {
            Text(
              stringResource(
                if (autoFailoverEnabled) R.string.proxies_autofailover_on
                else R.string.proxies_autofailover_off
              )
            )
          },
          modifier = Modifier.testTag("proxies_autofailover_chip")
        )
      }
      items(ProxySelectionStrategy.entries) { s ->
        FilterChip(
          selected = strategy == s,
          onClick = { onSelectStrategy(s) },
          label = { Text(s.label) },
          modifier = Modifier.testTag("proxies_strategy_${s.name.lowercase()}")
        )
      }
    }
  }
}

@Composable
private fun TunnelLiveBanner(
  tunnelState: TunnelState,
  verificationStatus: TunnelVerificationStatus,
  readinessPhase: String,
  ipv6Enabled: Boolean,
  dnsSummary: String,
  onStop: () -> Unit,
  onOpenDns: () -> Unit
) {
  val semantic = ConduitThemeExtras.colors
  TelemetryCard {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      val (badge, tone) = when (tunnelState) {
        is TunnelState.Connected -> when (verificationStatus) {
          TunnelVerificationStatus.VERIFIED -> stringResource(R.string.status_tunnel_telegram_verified) to PillTone.SUCCESS
          TunnelVerificationStatus.TUNNEL_CONNECTED_VERIFYING -> stringResource(R.string.status_tunnel_checking_telegram) to PillTone.WARNING
          TunnelVerificationStatus.TELEGRAM_UNREACHABLE -> stringResource(R.string.status_tunnel_telegram_unreachable) to PillTone.DANGER
          TunnelVerificationStatus.TIMED_OUT -> stringResource(R.string.status_tunnel_timed_out) to PillTone.DANGER
          TunnelVerificationStatus.FAILED -> stringResource(R.string.status_tunnel_check_failed) to PillTone.DANGER
          else -> stringResource(R.string.status_tunnel_connected) to PillTone.WARNING
        }
        is TunnelState.Starting -> stringResource(R.string.status_tunnel_starting) to PillTone.PRIMARY
        is TunnelState.Stopping -> stringResource(R.string.status_tunnel_stopping) to PillTone.WARNING
        is TunnelState.PreparingPermission -> stringResource(R.string.status_tunnel_vpn_permission) to PillTone.WARNING
        is TunnelState.Error -> stringResource(R.string.status_tunnel_error) to PillTone.DANGER
        TunnelState.Stopped -> when (verificationStatus) {
          TunnelVerificationStatus.TELEGRAM_UNREACHABLE -> TunnelVerificationStatus.TELEGRAM_UNREACHABLE.label to PillTone.DANGER
          TunnelVerificationStatus.TIMED_OUT -> TunnelVerificationStatus.TIMED_OUT.label to PillTone.DANGER
          TunnelVerificationStatus.FAILED -> TunnelVerificationStatus.FAILED.label to PillTone.DANGER
          else -> stringResource(R.string.status_tunnel_stopped) to PillTone.NEUTRAL
        }
      }
      StatusPill(text = badge, tone = tone, showDot = true)
      Text(
        text = stringResource(if (ipv6Enabled) R.string.status_ipv4_ipv6 else R.string.status_ipv4_only),
        style = MonoDataStyle,
        color = semantic.mutedText
      )
    }
    Spacer(modifier = Modifier.height(6.dp))
    val detail = when (tunnelState) {
      is TunnelState.Connected -> stringResource(
        R.string.proxies_tunnel_banner_connected,
        tunnelState.label,
        tunnelState.protocol.label,
        tunnelState.dnsSummary
      )
      is TunnelState.Starting -> stringResource(R.string.proxies_tunnel_starting, tunnelState.label)
      is TunnelState.Error -> tunnelState.reason
      else -> stringResource(R.string.proxies_tunnel_banner_idle, readinessPhase, dnsSummary)
    }
    Text(
      text = detail,
      style = MaterialTheme.typography.bodySmall,
      color = if (tunnelState is TunnelState.Error) semantic.danger else semantic.mutedText
    )
    Spacer(modifier = Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      if (tunnelState is TunnelState.Connected || tunnelState is TunnelState.Starting) {
        Button(onClick = onStop, modifier = Modifier.testTag("tunnel_banner_stop_button")) {
          Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(stringResource(R.string.proxies_stop_tunnel))
        }
      }
      TextButton(onClick = onOpenDns) {
        Text(stringResource(R.string.proxies_configure_dns))
      }
    }
  }
}

@Composable
private fun ProxyProfileCard(
  proxy: ProxyProfileModel,
  isTesting: Boolean,
  isActiveRoute: Boolean,
  isTunnelConnected: Boolean,
  isTunnelStarting: Boolean,
  verificationStatus: TunnelVerificationStatus? = null,
  onTest: () -> Unit,
  onToggle: (Boolean) -> Unit,
  onStartTunnel: () -> Unit,
  onStopTunnel: () -> Unit,
  onEdit: () -> Unit,
  onHistory: () -> Unit,
  onDuplicate: () -> Unit,
  onExport: () -> Unit,
  onMoveUp: () -> Unit,
  onMoveDown: () -> Unit,
  onDelete: () -> Unit
) {
  val semantic = ConduitThemeExtras.colors
  val tone = when {
    isTunnelConnected && verificationStatus == TunnelVerificationStatus.VERIFIED -> PillTone.SUCCESS
    isTunnelConnected && (verificationStatus == TunnelVerificationStatus.TELEGRAM_UNREACHABLE ||
      verificationStatus == TunnelVerificationStatus.TIMED_OUT ||
      verificationStatus == TunnelVerificationStatus.FAILED) -> PillTone.DANGER
    isTunnelConnected -> PillTone.WARNING
    isActiveRoute && proxy.healthStatus == ProxyHealthStatus.TELEGRAM_VERIFIED -> PillTone.SUCCESS
    proxy.healthStatus == ProxyHealthStatus.TELEGRAM_VERIFIED -> PillTone.SUCCESS
    proxy.healthStatus == ProxyHealthStatus.REACHABLE -> PillTone.WARNING
    proxy.healthStatus == ProxyHealthStatus.CONFIG_VALID -> PillTone.PRIMARY
    proxy.healthStatus == ProxyHealthStatus.UNREACHABLE -> PillTone.DANGER
    proxy.healthStatus == ProxyHealthStatus.TESTING -> PillTone.PRIMARY
    else -> PillTone.NEUTRAL
  }

  TelemetryCard {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
          StatusPill(text = proxy.protocol.label, tone = PillTone.PRIMARY)
          if (isActiveRoute) {
            StatusPill(text = stringResource(R.string.status_active), tone = PillTone.SUCCESS, showDot = true)
          }
          Text(
            text = proxy.label,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = "${proxy.host}:${proxy.port}",
          style = MonoDataStyle,
          color = semantic.mutedText,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
        if (proxy.configSummary.isNotBlank()) {
          Text(
            text = proxy.configSummary,
            style = MaterialTheme.typography.labelSmall,
            color = semantic.mutedText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
        }
      }
      Switch(checked = proxy.isEnabled, onCheckedChange = onToggle)
    }

    Spacer(modifier = Modifier.height(6.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      val displayLatency = proxy.averageLatencyMs ?: proxy.lastLatencyMs
      val statusLabel = when {
        isTunnelConnected -> when (verificationStatus) {
          TunnelVerificationStatus.VERIFIED -> stringResource(R.string.status_tunnel_telegram_verified)
          TunnelVerificationStatus.TUNNEL_CONNECTED_VERIFYING -> stringResource(R.string.status_tunnel_checking_telegram)
          TunnelVerificationStatus.TELEGRAM_UNREACHABLE -> stringResource(R.string.status_tunnel_telegram_unreachable)
          TunnelVerificationStatus.TIMED_OUT -> stringResource(R.string.status_tunnel_timed_out)
          TunnelVerificationStatus.FAILED -> stringResource(R.string.status_tunnel_check_failed)
          else -> stringResource(R.string.status_tunnel_connected)
        }
        isTunnelStarting -> stringResource(R.string.status_tunnel_starting)
        proxy.healthStatus == ProxyHealthStatus.TELEGRAM_VERIFIED && displayLatency != null ->
          stringResource(R.string.proxies_verified_with_latency, displayLatency)
        proxy.healthStatus == ProxyHealthStatus.REACHABLE && displayLatency != null ->
          stringResource(R.string.proxies_reachable_with_latency, displayLatency)
        proxy.healthStatus == ProxyHealthStatus.CONFIG_VALID && displayLatency != null ->
          stringResource(R.string.proxies_valid_with_latency, displayLatency)
        proxy.healthStatus == ProxyHealthStatus.UNREACHABLE && proxy.lastFailureKind != ProxyFailureKind.NONE ->
          proxy.lastFailureKind.label
        else -> proxy.healthStatus.label
      }
      StatusPill(text = statusLabel, tone = tone, showDot = true)
      Text(
        text = stringResource(R.string.proxies_card_group_priority, proxy.groupName, proxy.failoverPriority),
        style = MaterialTheme.typography.labelSmall,
        color = semantic.mutedText
      )
    }

    if (proxy.totalConnections > 0 || proxy.totalTransferredBytes > 0L || proxy.totalUptimeMillis > 0L) {
      Spacer(modifier = Modifier.height(4.dp))
      Text(
        text = stringResource(
          R.string.proxies_card_telemetry,
          proxy.successRatePercent,
          proxy.successfulConnections,
          proxy.totalConnections,
          Formatters.formatBytes(proxy.totalTransferredBytes),
          Formatters.formatDurationShort(proxy.totalUptimeMillis)
        ),
        style = MaterialTheme.typography.labelSmall,
        color = semantic.mutedText,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
    }

    if (!proxy.lastError.isNullOrBlank() && proxy.healthStatus == ProxyHealthStatus.UNREACHABLE) {
      Spacer(modifier = Modifier.height(4.dp))
      Text(
        text = proxy.lastError,
        style = MaterialTheme.typography.bodySmall,
        color = semantic.danger,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
      )
    }

    Spacer(modifier = Modifier.height(6.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Row {
        IconButton(onClick = onMoveUp) {
          Icon(Icons.Filled.ArrowUpward, contentDescription = stringResource(R.string.proxies_cd_move_up))
        }
        IconButton(onClick = onMoveDown) {
          Icon(Icons.Filled.ArrowDownward, contentDescription = stringResource(R.string.proxies_cd_move_down))
        }
        IconButton(onClick = onEdit) {
          Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.proxies_cd_edit))
        }
        IconButton(
          onClick = onHistory,
          modifier = Modifier.testTag("proxy_history_${proxy.id}")
        ) {
          Icon(Icons.Filled.History, contentDescription = stringResource(R.string.proxies_cd_history))
        }
        IconButton(onClick = onDuplicate) {
          Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.proxies_cd_duplicate))
        }
        IconButton(onClick = onExport) {
          Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.proxies_cd_export))
        }
      }
      IconButton(onClick = onDelete) {
        Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.proxies_cd_delete), tint = semantic.danger)
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      OutlinedButton(
        onClick = onTest,
        enabled = !isTesting,
        modifier = Modifier.weight(1f).testTag("proxy_test_${proxy.id}")
      ) {
        if (isTesting) {
          CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
          Spacer(Modifier.width(6.dp))
          Text(stringResource(R.string.proxies_testing))
        } else {
          Icon(Icons.Filled.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(4.dp))
          Text(stringResource(if (proxy.category == ProxyCategory.TELEGRAM_PROXY) R.string.action_test else R.string.action_verify))
        }
      }
      if (proxy.category == ProxyCategory.TUNNEL) {
        if (isTunnelConnected || isTunnelStarting) {
          Button(
            onClick = onStopTunnel,
            modifier = Modifier.weight(1f).testTag("tunnel_stop_${proxy.id}")
          ) {
            Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.action_disconnect))
          }
        } else {
          Button(
            onClick = onStartTunnel,
            modifier = Modifier.weight(1f).testTag("tunnel_start_${proxy.id}")
          ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.action_connect))
          }
        }
      }
    }
  }
}
