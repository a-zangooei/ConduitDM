package com.example.ui.screens.proxies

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.ProxyCategory
import com.example.domain.model.ProxyHealthStatus
import com.example.domain.model.ProxyProfileModel
import com.example.domain.model.ProxyProtocol
import com.example.ui.components.ConfirmActionDialog
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.PhaseNoticeBanner
import com.example.ui.components.PillTone
import com.example.ui.components.StatusPill
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.ConduitThemeExtras
import com.example.ui.theme.MonoDataStyle
import com.example.ui.viewmodel.ProxiesViewModel

@Composable
fun ProxiesScreen(
  viewModel: ProxiesViewModel,
  onMessage: (String) -> Unit,
  modifier: Modifier = Modifier
) {
  val allProxies by viewModel.proxies.collectAsStateWithLifecycle()
  val testingIds by viewModel.testingIds.collectAsStateWithLifecycle()
  val tunnelReadiness by viewModel.tunnelReadiness.collectAsStateWithLifecycle()

  var activeTab by remember { mutableIntStateOf(0) }
  var showAddDialog by remember { mutableStateOf(false) }
  var showImportDialog by remember { mutableStateOf(false) }
  var pendingDelete by remember { mutableStateOf<ProxyProfileModel?>(null) }

  val category = if (activeTab == 0) ProxyCategory.TELEGRAM_PROXY else ProxyCategory.TUNNEL
  val filtered = remember(allProxies, category) {
    allProxies.filter { it.category == category }
  }

  Scaffold(
    modifier = modifier.fillMaxSize(),
    floatingActionButton = {
      FloatingActionButton(
        onClick = { showAddDialog = true },
        modifier = Modifier.testTag("proxies_add_fab")
      ) {
        Icon(Icons.Filled.Add, contentDescription = "Add proxy profile")
      }
    }
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
    ) {
      TabRow(selectedTabIndex = activeTab) {
        Tab(
          selected = activeTab == 0,
          onClick = { activeTab = 0 },
          text = { Text("Telegram Proxies") },
          modifier = Modifier.testTag("proxies_tab_telegram")
        )
        Tab(
          selected = activeTab == 1,
          onClick = { activeTab = 1 },
          text = { Text("Tunnels") },
          modifier = Modifier.testTag("proxies_tab_tunnels")
        )
      }

      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 88.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        item {
          if (category == ProxyCategory.TELEGRAM_PROXY) {
            PhaseNoticeBanner(
              badge = "REAL TCP PROBE",
              message = "MTProto, SOCKS5, HTTP, and HTTPS endpoints support encrypted secret storage, URI import, failover priority, and live TCP socket reachability/RTT testing.",
              tone = PillTone.PRIMARY
            )
          } else {
            PhaseNoticeBanner(
              badge = tunnelReadiness.phaseLabel.uppercase(),
              message = "VLESS, VMess, Shadowsocks, Trojan, Hysteria2, TUIC, and WireGuard configs are stored encrypted. Bundling sing-box libbox.aar (~20–40+ MB, GPLv3) is scheduled for Phase 3."
            )
          }
        }

        item {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
          ) {
            OutlinedButton(
              onClick = { showImportDialog = true },
              modifier = Modifier.weight(1f).testTag("proxies_import_uri_button")
            ) {
              Icon(Icons.Filled.Link, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Import URI")
            }
            if (category == ProxyCategory.TELEGRAM_PROXY && filtered.isNotEmpty()) {
              OutlinedButton(
                onClick = {
                  viewModel.testAllTelegramProxies()
                  onMessage("Running TCP reachability checks")
                },
                modifier = Modifier.weight(1f).testTag("proxies_test_all_button")
              ) {
                Icon(Icons.Filled.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Test All")
              }
            }
          }
        }

        if (filtered.isEmpty()) {
          item {
            EmptyStatePanel(
              icon = if (category == ProxyCategory.TELEGRAM_PROXY) Icons.Filled.Lan else Icons.Filled.VpnLock,
              title = if (category == ProxyCategory.TELEGRAM_PROXY) "No Telegram proxies added" else "No tunnel profiles saved",
              description = if (category == ProxyCategory.TELEGRAM_PROXY) {
                "Add or import tg://proxy, socks5://, or http:// endpoints to test real TCP latency and configure automatic failover order."
              } else {
                "Import or store VLESS, VMess, Shadowsocks, Trojan, Hysteria2, TUIC, or WireGuard profiles ready for Phase 3 sing-box."
              },
              actionLabel = "Add Manually",
              onAction = { showAddDialog = true }
            )
          }
        } else {
          items(filtered, key = { it.id }) { proxy ->
            ProxyProfileCard(
              proxy = proxy,
              isTesting = testingIds.contains(proxy.id),
              onTest = { viewModel.testProxy(proxy) },
              onToggle = { enabled -> viewModel.toggleEnabled(proxy, enabled) },
              onMoveUp = { viewModel.movePriority(proxy, -10) },
              onMoveDown = { viewModel.movePriority(proxy, 10) },
              onDelete = { pendingDelete = proxy }
            )
          }
        }
      }
    }
  }

  if (showAddDialog) {
    AddProxyDialog(
      category = category,
      onDismiss = { showAddDialog = false },
      onSave = { label, protocol, host, port, user, secret, priority ->
        viewModel.saveProxy(
          label = label,
          protocol = protocol,
          hostRaw = host,
          portRaw = port,
          username = user,
          secretRaw = secret,
          priority = priority
        ) { result ->
          result.onSuccess {
            showAddDialog = false
            onMessage("Endpoint saved securely")
          }.onFailure { err ->
            onMessage(err.message ?: "Invalid proxy configuration")
          }
        }
      }
    )
  }

  if (showImportDialog) {
    ImportProxyUriDialog(
      onDismiss = { showImportDialog = false },
      onImport = { raw ->
        viewModel.importFromUri(raw) { result ->
          result.onSuccess { msg ->
            showImportDialog = false
            onMessage(msg)
          }.onFailure { err ->
            onMessage(err.message ?: "Could not parse URI")
          }
        }
      }
    )
  }

  pendingDelete?.let { proxy ->
    ConfirmActionDialog(
      title = "Delete endpoint?",
      message = "Remove '${proxy.label}' (${proxy.host}:${proxy.port})?",
      confirmLabel = "Delete",
      onConfirm = {
        viewModel.deleteProxy(proxy)
        pendingDelete = null
        onMessage("Endpoint deleted")
      },
      onDismiss = { pendingDelete = null }
    )
  }
}

@Composable
private fun ProxyProfileCard(
  proxy: ProxyProfileModel,
  isTesting: Boolean,
  onTest: () -> Unit,
  onToggle: (Boolean) -> Unit,
  onMoveUp: () -> Unit,
  onMoveDown: () -> Unit,
  onDelete: () -> Unit
) {
  val semantic = ConduitThemeExtras.colors
  val tone = when (proxy.healthStatus) {
    ProxyHealthStatus.REACHABLE -> PillTone.SUCCESS
    ProxyHealthStatus.UNREACHABLE -> PillTone.DANGER
    ProxyHealthStatus.TESTING -> PillTone.PRIMARY
    ProxyHealthStatus.ENGINE_PENDING -> PillTone.WARNING
    ProxyHealthStatus.UNTESTED -> PillTone.NEUTRAL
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
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          StatusPill(text = proxy.protocol.label.uppercase(), tone = PillTone.PRIMARY)
          Text(
            text = proxy.label,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
          text = "${proxy.host}:${proxy.port}",
          style = MonoDataStyle,
          color = semantic.mutedText,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
      }
      Switch(checked = proxy.isEnabled, onCheckedChange = onToggle)
    }

    Spacer(modifier = Modifier.height(8.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      StatusPill(
        text = if (proxy.lastLatencyMs != null && proxy.healthStatus == ProxyHealthStatus.REACHABLE) {
          "TCP ${proxy.lastLatencyMs} ms"
        } else {
          proxy.healthStatus.label.uppercase()
        },
        tone = tone,
        showDot = true
      )
      Text(
        text = "Failover #${proxy.failoverPriority}${if (proxy.hasSecret) " · Encrypted" else ""}",
        style = MaterialTheme.typography.labelSmall,
        color = semantic.mutedText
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
          Icon(Icons.Filled.ArrowUpward, contentDescription = "Increase failover priority")
        }
        IconButton(onClick = onMoveDown) {
          Icon(Icons.Filled.ArrowDownward, contentDescription = "Decrease failover priority")
        }
      }
      Row(verticalAlignment = Alignment.CenterVertically) {
        if (proxy.category == ProxyCategory.TELEGRAM_PROXY) {
          TextButton(onClick = onTest, enabled = !isTesting) {
            if (isTesting) {
              CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
              Spacer(Modifier.width(6.dp))
              Text("Probing…")
            } else {
              Icon(Icons.Filled.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(4.dp))
              Text("TCP Test")
            }
          }
        }
        IconButton(onClick = onDelete) {
          Icon(Icons.Filled.Delete, contentDescription = "Delete proxy", tint = semantic.danger)
        }
      }
    }
  }
}

@Composable
private fun AddProxyDialog(
  category: ProxyCategory,
  onDismiss: () -> Unit,
  onSave: (String, ProxyProtocol, String, String, String, String, Int) -> Unit
) {
  val protocols = remember(category) { ProxyProtocol.entries.filter { it.category == category } }
  var selectedProtocol by remember { mutableStateOf(protocols.first()) }
  var label by remember { mutableStateOf("") }
  var host by remember { mutableStateOf("") }
  var port by remember { mutableStateOf(protocols.first().defaultPort.toString()) }
  var username by remember { mutableStateOf("") }
  var secret by remember { mutableStateOf("") }
  var priority by remember { mutableStateOf("10") }
  var error by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        if (category == ProxyCategory.TELEGRAM_PROXY) "Add Telegram Proxy" else "Add Tunnel Profile",
        style = MaterialTheme.typography.headlineSmall
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(protocols) { p ->
            FilterChip(
              selected = selectedProtocol == p,
              onClick = {
                selectedProtocol = p
                port = p.defaultPort.toString()
              },
              label = { Text(p.label) }
            )
          }
        }
        OutlinedTextField(
          value = label,
          onValueChange = { label = it },
          label = { Text("Label") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = host,
            onValueChange = { host = it; error = null },
            label = { Text("Host / IP *") },
            singleLine = true,
            modifier = Modifier.weight(2f).testTag("proxy_host_input")
          )
          OutlinedTextField(
            value = port,
            onValueChange = { port = it; error = null },
            label = { Text("Port *") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f).testTag("proxy_port_input")
          )
        }
        if (selectedProtocol != ProxyProtocol.MTPROTO && category == ProxyCategory.TELEGRAM_PROXY) {
          OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text("Username (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
          )
        }
        OutlinedTextField(
          value = secret,
          onValueChange = { secret = it },
          label = {
            Text(
              when {
                selectedProtocol == ProxyProtocol.MTPROTO -> "MTProto Secret (encrypted)"
                category == ProxyCategory.TUNNEL -> "Config / Secret URI (encrypted)"
                else -> "Password (encrypted, optional)"
              }
            )
          },
          singleLine = true,
          visualTransformation = PasswordVisualTransformation(),
          modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
          value = priority,
          onValueChange = { priority = it },
          label = { Text("Failover priority (lower = first)") },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          isError = error != null,
          supportingText = error?.let { msg -> { Text(msg) } },
          modifier = Modifier.fillMaxWidth()
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          if (host.isBlank() || port.isBlank()) error = "Host and port are required."
          else onSave(label, selectedProtocol, host, port, username, secret, priority.toIntOrNull() ?: 100)
        },
        modifier = Modifier.testTag("save_proxy_button")
      ) {
        Text("Save")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
  )
}

@Composable
private fun ImportProxyUriDialog(
  onDismiss: () -> Unit,
  onImport: (String) -> Unit
) {
  var uriText by remember { mutableStateOf("") }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Import Proxy / Tunnel URI", style = MaterialTheme.typography.headlineSmall) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          "Supports tg://proxy, t.me/proxy, socks5://, http://, https://, vless://, vmess://, ss://, trojan://, hysteria2://, tuic://, wireguard://.",
          style = MaterialTheme.typography.bodySmall,
          color = ConduitThemeExtras.colors.mutedText
        )
        OutlinedTextField(
          value = uriText,
          onValueChange = { uriText = it },
          label = { Text("Paste URI") },
          maxLines = 4,
          modifier = Modifier.fillMaxWidth().testTag("import_uri_input")
        )
      }
    },
    confirmButton = {
      Button(onClick = { onImport(uriText) }, modifier = Modifier.testTag("import_uri_confirm")) {
        Text("Import")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
  )
}
