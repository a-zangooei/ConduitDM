package com.example.ui.screens.proxies

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.AppSettings
import com.example.domain.model.ParsedProxyConfig
import com.example.domain.model.ProxyCategory
import com.example.domain.model.ProxyExportMode
import com.example.domain.model.ProxyFailureKind
import com.example.domain.model.ProxyHealthEventModel
import com.example.domain.model.ProxyProfileModel
import com.example.domain.model.ProxyProtocol
import com.example.domain.model.ProxySourceType
import com.example.domain.model.SubscriptionPreviewItem
import com.example.domain.util.Formatters
import com.example.domain.util.ProxyConfigCodec
import com.example.ui.components.PillTone
import com.example.ui.components.StatusPill
import com.example.ui.theme.ConduitThemeExtras
import com.example.ui.theme.MonoDataStyle

@Composable
internal fun AddEditProxyDialog(
  category: ProxyCategory,
  editingId: Long,
  initialConfig: ParsedProxyConfig?,
  initialPriority: Int,
  onDismiss: () -> Unit,
  onSave: (Long, ParsedProxyConfig, Int) -> Unit
) {
  val resources = LocalResources.current
  val defaultGroup = stringResource(R.string.proxies_group_default)
  val protocols = remember(category) { ProxyProtocol.entries.filter { it.category == category } }
  var selectedProtocol by remember { mutableStateOf(initialConfig?.protocol ?: protocols.first()) }
  var label by remember { mutableStateOf(initialConfig?.label.orEmpty()) }
  var groupName by remember { mutableStateOf(initialConfig?.groupName.orEmpty().ifBlank { defaultGroup }) }
  var host by remember { mutableStateOf(initialConfig?.host.orEmpty()) }
  var port by remember { mutableStateOf((initialConfig?.port ?: selectedProtocol.defaultPort).toString()) }
  var priority by remember { mutableStateOf(initialPriority.toString()) }

  // Auth / protocol-specific fields
  var username by remember { mutableStateOf(initialConfig?.username.orEmpty()) }
  var password by remember { mutableStateOf(initialConfig?.password.orEmpty()) }
  var secret by remember { mutableStateOf(initialConfig?.secret.orEmpty()) }
  var uuid by remember { mutableStateOf(initialConfig?.uuid.orEmpty()) }
  var cipher by remember {
    mutableStateOf(
      initialConfig?.cipher.orEmpty().ifBlank {
        if (selectedProtocol == ProxyProtocol.SHADOWSOCKS) "aes-256-gcm" else "auto"
      }
    )
  }
  var tlsEnabled by remember { mutableStateOf(initialConfig?.tlsEnabled ?: (selectedProtocol in setOf(ProxyProtocol.HTTPS, ProxyProtocol.TROJAN, ProxyProtocol.HYSTERIA2, ProxyProtocol.TUIC))) }
  var serverName by remember { mutableStateOf(initialConfig?.serverName.orEmpty()) }
  var transportType by remember { mutableStateOf(initialConfig?.transportType.orEmpty().ifBlank { "tcp" }) }
  var transportPath by remember { mutableStateOf(initialConfig?.transportPath.orEmpty()) }
  var transportHost by remember { mutableStateOf(initialConfig?.transportHost.orEmpty()) }
  var serviceName by remember { mutableStateOf(initialConfig?.serviceName.orEmpty()) }
  var flow by remember { mutableStateOf(initialConfig?.flow.orEmpty()) }
  var realityPubKey by remember { mutableStateOf(initialConfig?.realityPublicKey.orEmpty()) }
  var realityShortId by remember { mutableStateOf(initialConfig?.realityShortId.orEmpty()) }
  var obfsType by remember { mutableStateOf(initialConfig?.obfsType.orEmpty()) }
  var obfsPassword by remember { mutableStateOf(initialConfig?.obfsPassword.orEmpty()) }
  var congestionControl by remember { mutableStateOf(initialConfig?.congestionControl.orEmpty().ifBlank { "bbr" }) }
  var udpRelayMode by remember { mutableStateOf(initialConfig?.udpRelayMode.orEmpty().ifBlank { "native" }) }
  var wgPrivateKey by remember { mutableStateOf(initialConfig?.wgPrivateKey.orEmpty()) }
  var wgPeerPublicKey by remember { mutableStateOf(initialConfig?.wgPeerPublicKey.orEmpty()) }
  var wgPreSharedKey by remember { mutableStateOf(initialConfig?.wgPreSharedKey.orEmpty()) }
  var wgLocalAddress by remember { mutableStateOf(initialConfig?.wgLocalAddress.orEmpty().ifBlank { "10.0.0.2/32" }) }
  var wgMtu by remember { mutableStateOf((initialConfig?.wgMtu ?: 1420).toString()) }
  var error by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        text = when {
          editingId > 0L -> stringResource(R.string.proxies_add_edit_title, selectedProtocol.label)
          category == ProxyCategory.TELEGRAM_PROXY -> stringResource(R.string.proxies_add_tg_title)
          else -> stringResource(R.string.proxies_add_tunnel_title)
        },
        style = MaterialTheme.typography.headlineSmall
      )
    },
    text = {
      Column(
        modifier = Modifier
          .verticalScroll(rememberScrollState())
          .imePadding(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        if (editingId == 0L) {
          LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(protocols) { p ->
              FilterChip(
                selected = selectedProtocol == p,
                onClick = {
                  selectedProtocol = p
                  port = p.defaultPort.toString()
                  error = null
                },
                label = { Text(p.label) },
                modifier = Modifier.testTag("proxy_proto_${p.name.lowercase()}")
              )
            }
          }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = label,
            onValueChange = { label = it },
            label = { Text(stringResource(R.string.proxies_field_label)) },
            singleLine = true,
            modifier = Modifier.weight(1.2f).testTag("proxy_label_input")
          )
          OutlinedTextField(
            value = groupName,
            onValueChange = { groupName = it },
            label = { Text(stringResource(R.string.proxies_field_group)) },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("proxy_group_input")
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = host,
            onValueChange = { host = it; error = null },
            label = { Text(stringResource(R.string.proxies_field_host)) },
            singleLine = true,
            modifier = Modifier.weight(2f).testTag("proxy_host_input")
          )
          OutlinedTextField(
            value = port,
            onValueChange = { port = it; error = null },
            label = { Text(stringResource(R.string.proxies_field_port)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f).testTag("proxy_port_input")
          )
        }

        when (selectedProtocol) {
          ProxyProtocol.MTPROTO -> {
            OutlinedTextField(
              value = secret,
              onValueChange = { secret = it; error = null },
              label = { Text(stringResource(R.string.proxies_field_secret)) },
              singleLine = true,
              visualTransformation = PasswordVisualTransformation(),
              modifier = Modifier.fillMaxWidth().testTag("proxy_secret_input")
            )
          }
          ProxyProtocol.SOCKS5, ProxyProtocol.HTTP, ProxyProtocol.HTTPS -> {
            OutlinedTextField(
              value = username,
              onValueChange = { username = it },
              label = { Text(stringResource(R.string.proxies_field_username)) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
              value = password,
              onValueChange = { password = it },
              label = { Text(stringResource(R.string.proxies_field_password_opt)) },
              singleLine = true,
              visualTransformation = PasswordVisualTransformation(),
              modifier = Modifier.fillMaxWidth()
            )
          }
          ProxyProtocol.VLESS -> {
            OutlinedTextField(
              value = uuid,
              onValueChange = { uuid = it; error = null },
              label = { Text(stringResource(R.string.proxies_field_uuid)) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("proxy_uuid_input")
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedTextField(
                value = transportType,
                onValueChange = { transportType = it },
                label = { Text(stringResource(R.string.proxies_field_transport)) },
                singleLine = true,
                modifier = Modifier.weight(1f)
              )
              OutlinedTextField(
                value = serverName,
                onValueChange = { serverName = it },
                label = { Text(stringResource(R.string.proxies_field_sni)) },
                singleLine = true,
                modifier = Modifier.weight(1f)
              )
            }
            OutlinedTextField(
              value = flow,
              onValueChange = { flow = it },
              label = { Text(stringResource(R.string.proxies_field_flow)) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
              value = realityPubKey,
              onValueChange = { realityPubKey = it },
              label = { Text(stringResource(R.string.proxies_field_reality_pub)) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth()
            )
            if (realityPubKey.isNotBlank()) {
              OutlinedTextField(
                value = realityShortId,
                onValueChange = { realityShortId = it },
                label = { Text(stringResource(R.string.proxies_field_reality_sid)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
              )
            }
            if (transportType.equals("ws", true)) {
              OutlinedTextField(
                value = transportPath,
                onValueChange = { transportPath = it },
                label = { Text(stringResource(R.string.proxies_field_ws_path)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
              )
              OutlinedTextField(
                value = transportHost,
                onValueChange = { transportHost = it },
                label = { Text(stringResource(R.string.proxies_field_ws_host)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
              )
            }
            if (transportType.equals("grpc", true)) {
              OutlinedTextField(
                value = serviceName,
                onValueChange = { serviceName = it },
                label = { Text(stringResource(R.string.proxies_field_grpc_service)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
              )
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(stringResource(R.string.proxies_field_enable_tls), style = MaterialTheme.typography.bodyMedium)
              Switch(checked = tlsEnabled, onCheckedChange = { tlsEnabled = it })
            }
          }
          ProxyProtocol.VMESS -> {
            OutlinedTextField(
              value = uuid,
              onValueChange = { uuid = it; error = null },
              label = { Text(stringResource(R.string.proxies_field_uuid)) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedTextField(
                value = cipher,
                onValueChange = { cipher = it },
                label = { Text(stringResource(R.string.proxies_field_security)) },
                singleLine = true,
                modifier = Modifier.weight(1f)
              )
              OutlinedTextField(
                value = transportType,
                onValueChange = { transportType = it },
                label = { Text(stringResource(R.string.proxies_field_transport_short)) },
                singleLine = true,
                modifier = Modifier.weight(1f)
              )
            }
            OutlinedTextField(
              value = serverName,
              onValueChange = { serverName = it },
              label = { Text(stringResource(R.string.proxies_field_sni)) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth()
            )
            if (transportType.equals("ws", true)) {
              OutlinedTextField(
                value = transportPath,
                onValueChange = { transportPath = it },
                label = { Text(stringResource(R.string.proxies_field_ws_path_short)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
              )
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(stringResource(R.string.proxies_field_enable_tls), style = MaterialTheme.typography.bodyMedium)
              Switch(checked = tlsEnabled, onCheckedChange = { tlsEnabled = it })
            }
          }
          ProxyProtocol.SHADOWSOCKS -> {
            OutlinedTextField(
              value = cipher,
              onValueChange = { cipher = it; error = null },
              label = { Text(stringResource(R.string.proxies_field_cipher)) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
              value = password,
              onValueChange = { password = it; secret = it; error = null },
              label = { Text(stringResource(R.string.proxies_field_password_req)) },
              singleLine = true,
              visualTransformation = PasswordVisualTransformation(),
              modifier = Modifier.fillMaxWidth()
            )
          }
          ProxyProtocol.TROJAN -> {
            OutlinedTextField(
              value = password,
              onValueChange = { password = it; error = null },
              label = { Text(stringResource(R.string.proxies_field_password_req)) },
              singleLine = true,
              visualTransformation = PasswordVisualTransformation(),
              modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
              value = serverName,
              onValueChange = { serverName = it },
              label = { Text(stringResource(R.string.proxies_field_sni)) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth()
            )
          }
          ProxyProtocol.HYSTERIA2 -> {
            OutlinedTextField(
              value = password,
              onValueChange = { password = it; error = null },
              label = { Text(stringResource(R.string.proxies_field_auth_password)) },
              singleLine = true,
              visualTransformation = PasswordVisualTransformation(),
              modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
              value = serverName,
              onValueChange = { serverName = it },
              label = { Text(stringResource(R.string.proxies_field_sni)) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedTextField(
                value = obfsType,
                onValueChange = { obfsType = it },
                label = { Text(stringResource(R.string.proxies_field_obfs)) },
                singleLine = true,
                modifier = Modifier.weight(1f)
              )
              OutlinedTextField(
                value = obfsPassword,
                onValueChange = { obfsPassword = it },
                label = { Text(stringResource(R.string.proxies_field_obfs_password)) },
                singleLine = true,
                modifier = Modifier.weight(1f)
              )
            }
          }
          ProxyProtocol.TUIC -> {
            OutlinedTextField(
              value = uuid,
              onValueChange = { uuid = it; error = null },
              label = { Text(stringResource(R.string.proxies_field_uuid)) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
              value = password,
              onValueChange = { password = it; error = null },
              label = { Text(stringResource(R.string.proxies_field_password_req)) },
              singleLine = true,
              visualTransformation = PasswordVisualTransformation(),
              modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedTextField(
                value = congestionControl,
                onValueChange = { congestionControl = it },
                label = { Text(stringResource(R.string.proxies_field_cc)) },
                singleLine = true,
                modifier = Modifier.weight(1f)
              )
              OutlinedTextField(
                value = udpRelayMode,
                onValueChange = { udpRelayMode = it },
                label = { Text(stringResource(R.string.proxies_field_udp)) },
                singleLine = true,
                modifier = Modifier.weight(1f)
              )
            }
          }
          ProxyProtocol.WIREGUARD -> {
            OutlinedTextField(
              value = wgPrivateKey,
              onValueChange = { wgPrivateKey = it; error = null },
              label = { Text(stringResource(R.string.proxies_field_wg_private)) },
              singleLine = true,
              visualTransformation = PasswordVisualTransformation(),
              modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
              value = wgPeerPublicKey,
              onValueChange = { wgPeerPublicKey = it; error = null },
              label = { Text(stringResource(R.string.proxies_field_wg_public)) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
              value = wgPreSharedKey,
              onValueChange = { wgPreSharedKey = it },
              label = { Text(stringResource(R.string.proxies_field_wg_psk)) },
              singleLine = true,
              visualTransformation = PasswordVisualTransformation(),
              modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedTextField(
                value = wgLocalAddress,
                onValueChange = { wgLocalAddress = it },
                label = { Text(stringResource(R.string.proxies_field_wg_cidr)) },
                singleLine = true,
                modifier = Modifier.weight(1.5f)
              )
              OutlinedTextField(
                value = wgMtu,
                onValueChange = { wgMtu = it },
                label = { Text(stringResource(R.string.proxies_field_wg_mtu)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
              )
            }
          }
        }

        OutlinedTextField(
          value = priority,
          onValueChange = { priority = it },
          label = { Text(stringResource(R.string.proxies_field_priority)) },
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
          val portNum = port.trim().toIntOrNull()
          if (portNum == null || portNum !in 1..65535) {
            error = resources.getString(R.string.proxies_err_invalid_port)
            return@Button
          }
          val cfg = ParsedProxyConfig(
            label = label.trim(),
            protocol = selectedProtocol,
            host = host.trim(),
            port = portNum,
            username = username.trim(),
            password = password,
            secret = secret,
            uuid = uuid.trim(),
            cipher = cipher.trim(),
            tlsEnabled = tlsEnabled,
            serverName = serverName.trim(),
            transportType = transportType.trim().lowercase().ifBlank { "tcp" },
            transportPath = transportPath.trim(),
            transportHost = transportHost.trim(),
            serviceName = serviceName.trim(),
            flow = flow.trim(),
            realityPublicKey = realityPubKey.trim(),
            realityShortId = realityShortId.trim(),
            obfsType = obfsType.trim(),
            obfsPassword = obfsPassword,
            congestionControl = congestionControl.trim().ifBlank { "bbr" },
            udpRelayMode = udpRelayMode.trim().ifBlank { "native" },
            wgPrivateKey = wgPrivateKey.trim(),
            wgPeerPublicKey = wgPeerPublicKey.trim(),
            wgPreSharedKey = wgPreSharedKey.trim(),
            wgLocalAddress = wgLocalAddress.trim().ifBlank { "10.0.0.2/32" },
            wgMtu = wgMtu.trim().toIntOrNull()?.coerceIn(1280, 1500) ?: 1420,
            groupName = groupName.trim().ifBlank { defaultGroup },
            sourceType = initialConfig?.sourceType ?: ProxySourceType.MANUAL
          )
          val check = ProxyConfigCodec.validate(cfg)
          if (check.isFailure) {
            error = check.exceptionOrNull()?.message ?: resources.getString(R.string.proxies_err_invalid_config)
            return@Button
          }
          onSave(editingId, cfg, priority.toIntOrNull() ?: 100)
        },
        modifier = Modifier.testTag("save_proxy_button")
      ) {
        Text(stringResource(R.string.action_save))
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
  )
}

@Composable
internal fun ImportProxyDialog(
  subscriptionItems: List<SubscriptionPreviewItem>,
  subscriptionLoading: Boolean,
  subscriptionError: String?,
  onDismiss: () -> Unit,
  onReadClipboard: () -> String,
  onPickQrImage: (String) -> Unit,
  onPickConfigFile: (String) -> Unit,
  onImportRaw: (String, ProxySourceType, String) -> Unit,
  onFetchSubscription: (String) -> Unit,
  onToggleSubItem: (Int) -> Unit,
  onCommitSubscription: (String) -> Unit
) {
  val importedDefault = stringResource(R.string.proxies_group_imported)
  var mode by remember { mutableIntStateOf(0) } // 0 = Link/Paste, 1 = Subscription
  var rawText by remember { mutableStateOf("") }
  var subUrl by remember { mutableStateOf("") }
  var groupName by remember { mutableStateOf(importedDefault) }
  val semantic = ConduitThemeExtras.colors

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.proxies_import_title), style = MaterialTheme.typography.headlineSmall) },
    text = {
      Column(
        modifier = Modifier
          .verticalScroll(rememberScrollState())
          .imePadding(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(
            selected = mode == 0,
            onClick = { mode = 0 },
            label = { Text(stringResource(R.string.proxies_import_mode_direct)) },
            modifier = Modifier.testTag("import_mode_direct")
          )
          FilterChip(
            selected = mode == 1,
            onClick = { mode = 1 },
            label = { Text(stringResource(R.string.proxies_import_mode_sub)) },
            modifier = Modifier.testTag("import_mode_subscription")
          )
        }

        OutlinedTextField(
          value = groupName,
          onValueChange = { groupName = it },
          label = { Text(stringResource(R.string.proxies_import_group_label)) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("import_group_input")
        )

        if (mode == 0) {
          Text(
            text = stringResource(R.string.proxies_import_supported_desc),
            style = MaterialTheme.typography.bodySmall,
            color = semantic.mutedText
          )
          OutlinedTextField(
            value = rawText,
            onValueChange = { rawText = it },
            label = { Text(stringResource(R.string.proxies_import_paste_label)) },
            maxLines = 4,
            modifier = Modifier.fillMaxWidth().testTag("import_uri_input")
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            OutlinedButton(
              onClick = { rawText = onReadClipboard() },
              modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("import_clipboard_button")
            ) {
              Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text(stringResource(R.string.proxies_import_paste_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
              onClick = { onPickQrImage(groupName) },
              modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("import_qr_picker_button")
            ) {
              Icon(Icons.Filled.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text(stringResource(R.string.proxies_import_qr_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
              onClick = { onPickConfigFile(groupName) },
              modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("import_file_picker_button")
            ) {
              Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text(stringResource(R.string.proxies_import_file_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
          }
        } else {
          Text(
            text = stringResource(R.string.proxies_import_sub_desc),
            style = MaterialTheme.typography.bodySmall,
            color = semantic.mutedText
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            OutlinedTextField(
              value = subUrl,
              onValueChange = { subUrl = it },
              label = { Text(stringResource(R.string.proxies_import_sub_url)) },
              singleLine = true,
              modifier = Modifier.weight(1f).testTag("import_sub_url_input")
            )
            Button(
              onClick = { onFetchSubscription(subUrl) },
              enabled = !subscriptionLoading && subUrl.isNotBlank(),
              modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("import_sub_fetch_button")
            ) {
              if (subscriptionLoading) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
              } else {
                Text(stringResource(R.string.proxies_import_sub_fetch))
              }
            }
          }

          if (!subscriptionError.isNullOrBlank()) {
            Text(subscriptionError, style = MaterialTheme.typography.bodySmall, color = semantic.danger)
          }

          if (subscriptionItems.isNotEmpty()) {
            val validCount = subscriptionItems.count { it.isValid }
            Text(
              text = stringResource(R.string.proxies_import_sub_counts, validCount, subscriptionItems.size - validCount),
              style = MaterialTheme.typography.labelMedium,
              color = semantic.mutedText
            )
            Column(
              modifier = Modifier.fillMaxWidth(),
              verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
              subscriptionItems.forEach { item ->
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(enabled = item.isValid) { onToggleSubItem(item.id) }
                    .padding(vertical = 4.dp),
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Checkbox(
                    checked = item.isSelected,
                    onCheckedChange = { onToggleSubItem(item.id) },
                    enabled = item.isValid
                  )
                  Column(modifier = Modifier.weight(1f)) {
                    Text(
                      text = item.config?.let { "${it.protocol.label} · ${it.label}" } ?: item.rawLine,
                      style = MaterialTheme.typography.bodySmall,
                      color = if (item.isValid) MaterialTheme.colorScheme.onSurface else semantic.danger,
                      maxLines = 2,
                      overflow = TextOverflow.Ellipsis
                    )
                    if (!item.errorReason.isNullOrBlank()) {
                      Text(
                        text = item.errorReason,
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.danger,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                      )
                    }
                  }
                }
                HorizontalDivider()
              }
            }
          }
        }
      }
    },
    confirmButton = {
      if (mode == 0) {
        Button(
          onClick = { onImportRaw(rawText, ProxySourceType.SHARE_LINK, groupName) },
          enabled = rawText.isNotBlank(),
          modifier = Modifier.heightIn(min = 48.dp).testTag("import_uri_confirm")
        ) {
          Text(stringResource(R.string.action_import))
        }
      } else {
        val selectedCount = subscriptionItems.count { it.isValid && it.isSelected }
        Button(
          onClick = { onCommitSubscription(groupName) },
          enabled = selectedCount > 0,
          modifier = Modifier.heightIn(min = 48.dp).testTag("import_sub_commit_button")
        ) {
          Text(stringResource(R.string.proxies_import_count_btn, selectedCount))
        }
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } }
  )
}

@Composable
internal fun ExportProxyDialog(
  label: String,
  onGenerate: (ProxyExportMode) -> String,
  onCopy: (String) -> Unit,
  onDismiss: () -> Unit
) {
  var mode by remember { mutableStateOf(ProxyExportMode.REDACTED_SUMMARY) }
  val content = remember(mode) { onGenerate(mode) }
  val semantic = ConduitThemeExtras.colors

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.proxies_export_title, label), style = MaterialTheme.typography.headlineSmall) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          items(ProxyExportMode.entries) { m ->
            FilterChip(
              selected = mode == m,
              onClick = { mode = m },
              label = { Text(m.label) }
            )
          }
        }
        if (mode == ProxyExportMode.FULL_CREDENTIALS) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = semantic.warning, modifier = Modifier.size(18.dp))
            Text(
              text = stringResource(R.string.proxies_export_warning),
              style = MaterialTheme.typography.bodySmall,
              color = semantic.warning
            )
          }
        }
        OutlinedTextField(
          value = content,
          onValueChange = {},
          readOnly = true,
          textStyle = MonoDataStyle,
          maxLines = 6,
          modifier = Modifier.fillMaxWidth()
        )
      }
    },
    confirmButton = {
      Button(onClick = { onCopy(content) }, modifier = Modifier.testTag("export_copy_button")) {
        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.action_copy))
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } }
  )
}

@Composable
internal fun TunnelNetworkDialog(
  settings: AppSettings,
  onDismiss: () -> Unit,
  onSave: (Boolean, String, String, Int) -> Unit
) {
  var ipv6 by remember { mutableStateOf(settings.tunnelIpv6Enabled) }
  var primaryDns by remember { mutableStateOf(settings.tunnelPrimaryDns) }
  var fallbackDns by remember { mutableStateOf(settings.tunnelFallbackDns) }
  var mtu by remember { mutableIntStateOf(settings.tunnelMtu.coerceIn(1280, 1500)) }
  var error by remember { mutableStateOf<String?>(null) }
  val semantic = ConduitThemeExtras.colors

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.proxies_tunnel_dialog_title), style = MaterialTheme.typography.headlineSmall) },
    text = {
      Column(
        modifier = Modifier
          .verticalScroll(rememberScrollState())
          .imePadding(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        Text(
          text = stringResource(R.string.proxies_tunnel_dialog_scope),
          style = MaterialTheme.typography.bodySmall,
          color = semantic.mutedText
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.proxies_tunnel_ipv6_title), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.proxies_tunnel_ipv6_sub), style = MaterialTheme.typography.bodySmall, color = semantic.mutedText)
          }
          Switch(
            checked = ipv6,
            onCheckedChange = { ipv6 = it },
            modifier = Modifier.testTag("tunnel_ipv6_switch")
          )
        }
        OutlinedTextField(
          value = primaryDns,
          onValueChange = { primaryDns = it; error = null },
          label = { Text(stringResource(R.string.proxies_tunnel_primary_dns)) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("tunnel_primary_dns_input")
        )
        OutlinedTextField(
          value = fallbackDns,
          onValueChange = { fallbackDns = it; error = null },
          label = { Text(stringResource(R.string.proxies_tunnel_fallback_dns)) },
          singleLine = true,
          isError = error != null,
          supportingText = error?.let { msg -> { Text(msg) } },
          modifier = Modifier.fillMaxWidth().testTag("tunnel_fallback_dns_input")
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
          text = stringResource(R.string.proxies_tunnel_mtu, mtu),
          style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
        )
        Slider(
          value = mtu.toFloat(),
          onValueChange = { mtu = (it.toInt() / 10) * 10 },
          valueRange = 1280f..1500f,
          modifier = Modifier.testTag("tunnel_mtu_slider")
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val p = ProxyConfigCodec.validateDnsServer(primaryDns)
          if (p.isFailure) {
            error = p.exceptionOrNull()?.message
            return@Button
          }
          if (fallbackDns.isNotBlank()) {
            val f = ProxyConfigCodec.validateDnsServer(fallbackDns)
            if (f.isFailure) {
              error = f.exceptionOrNull()?.message
              return@Button
            }
          }
          onSave(ipv6, primaryDns.trim(), fallbackDns.trim(), mtu)
        },
        modifier = Modifier.testTag("tunnel_dns_save_button")
      ) {
        Text(stringResource(R.string.action_save))
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
  )
}

@Composable
internal fun ProxyHealthHistoryDialog(
  proxy: ProxyProfileModel,
  events: List<ProxyHealthEventModel>,
  onClearHistory: () -> Unit,
  onDismiss: () -> Unit
) {
  val semantic = ConduitThemeExtras.colors
  val avgLatencyLabel = (proxy.averageLatencyMs ?: proxy.lastLatencyMs)?.let {
    stringResource(R.string.proxies_latency_ms, it)
  } ?: "--"
  val samplesLabel = pluralStringResource(
    R.plurals.proxies_latency_samples,
    proxy.latencySamplesCount,
    proxy.latencySamplesCount
  )

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        text = stringResource(R.string.proxies_history_title, proxy.label),
        style = MaterialTheme.typography.headlineSmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
    },
    text = {
      Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        Text(
          text = stringResource(
            R.string.proxies_history_connections,
            proxy.successfulConnections,
            proxy.totalConnections,
            proxy.successRatePercent,
            proxy.failedConnections,
            proxy.consecutiveTimeouts
          ),
          style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
          color = MaterialTheme.colorScheme.onSurface
        )
        Text(
          text = stringResource(
            R.string.proxies_history_rtt,
            avgLatencyLabel,
            samplesLabel,
            Formatters.formatBytes(proxy.totalTransferredBytes),
            Formatters.formatDurationShort(proxy.totalUptimeMillis)
          ),
          style = MaterialTheme.typography.labelSmall,
          color = semantic.mutedText
        )
        HorizontalDivider()
        if (events.isEmpty()) {
          Text(
            text = stringResource(R.string.proxies_history_empty),
            style = MaterialTheme.typography.bodySmall,
            color = semantic.mutedText
          )
        } else {
          Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            events.forEach { ev ->
              Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Text(ev.eventType.label, style = MaterialTheme.typography.labelMedium)
                  Text(
                    Formatters.formatTime(ev.timestampMillis),
                    style = MonoDataStyle,
                    color = semantic.mutedText
                  )
                }
                Row(
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  StatusPill(
                    text = stringResource(if (ev.reachabilityOk) R.string.status_proxy_reachable else R.string.status_unreachable),
                    tone = if (ev.reachabilityOk) PillTone.SUCCESS else PillTone.DANGER
                  )
                  StatusPill(
                    text = when {
                      ev.telegramOk -> stringResource(R.string.status_telegram_verified)
                      ev.failureKind == ProxyFailureKind.NONE -> stringResource(R.string.status_not_checked)
                      else -> ev.failureKind.label
                    },
                    tone = if (ev.telegramOk) PillTone.SUCCESS else if (ev.failureKind == ProxyFailureKind.NONE) PillTone.NEUTRAL else PillTone.WARNING
                  )
                  ev.latencyMs?.let { lat ->
                    Text(stringResource(R.string.proxies_latency_ms, lat), style = MonoDataStyle, color = semantic.mutedText)
                  }
                }
                if (ev.detail.isNotBlank()) {
                  Text(
                    ev.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.mutedText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                  )
                }
              }
              HorizontalDivider()
            }
          }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
    },
    dismissButton = {
      if (events.isNotEmpty()) {
        TextButton(onClick = onClearHistory) { Text(stringResource(R.string.action_clear)) }
      }
    }
  )
}

