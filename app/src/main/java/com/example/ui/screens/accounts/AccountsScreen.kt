package com.example.ui.screens.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.model.AccountAuthState
import com.example.domain.model.ApiCredentialProfile
import com.example.domain.model.TelegramAccountModel
import com.example.domain.model.TelegramAccountSessionSnapshot
import com.example.domain.model.TelegramConnectionState
import com.example.ui.components.ConfirmActionDialog
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.PhaseNoticeBanner
import com.example.ui.components.PillTone
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.ConduitThemeExtras
import com.example.ui.theme.MonoDataStyle
import com.example.ui.viewmodel.AccountsViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AccountsScreen(
  viewModel: AccountsViewModel,
  onMessage: (String) -> Unit,
  modifier: Modifier = Modifier
) {
  val resources = LocalResources.current
  val apiProfiles by viewModel.apiProfiles.collectAsStateWithLifecycle()
  val accounts by viewModel.accounts.collectAsStateWithLifecycle()
  val sessions by viewModel.sessions.collectAsStateWithLifecycle()
  val readiness by viewModel.engineReadiness.collectAsStateWithLifecycle()

  var showAddApiDialog by remember { mutableStateOf(false) }
  var showAddAccountDialog by remember { mutableStateOf(false) }
  var pendingDeleteApi by remember { mutableStateOf<ApiCredentialProfile?>(null) }
  var pendingDeleteAccount by remember { mutableStateOf<TelegramAccountModel?>(null) }
  var pendingLogoutAccount by remember { mutableStateOf<TelegramAccountModel?>(null) }
  var activeAuthAccountId by remember { mutableStateOf<Long?>(null) }

  val semantic = ConduitThemeExtras.colors

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    item {
      PhaseNoticeBanner(
        badge = readiness.phaseLabel,
        message = stringResource(R.string.accounts_banner)
      )
    }

    // API Credentials Section
    item {
      SectionHeader(
        title = stringResource(R.string.accounts_api_section),
        actionLabel = stringResource(R.string.action_add),
        onActionClick = { showAddApiDialog = true }
      )
    }

    if (apiProfiles.isEmpty()) {
      item {
        EmptyStatePanel(
          icon = Icons.Filled.Key,
          title = stringResource(R.string.accounts_empty_api_title),
          description = stringResource(R.string.accounts_empty_api_desc),
          actionLabel = stringResource(R.string.accounts_action_add_api),
          actionTestTag = "accounts_add_api_button",
          onAction = { showAddApiDialog = true }
        )
      }
    } else {
      items(apiProfiles, key = { "api_${it.id}" }) { profile ->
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
                Text(profile.label, style = MaterialTheme.typography.titleSmall)
                if (profile.isActive) {
                  StatusPill(text = stringResource(R.string.status_active), tone = PillTone.SUCCESS, showDot = true)
                }
              }
              Spacer(modifier = Modifier.height(6.dp))
              Text(
                stringResource(R.string.accounts_api_id_line, profile.apiId),
                style = MonoDataStyle,
                color = semantic.mutedText
              )
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
              ) {
                Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(13.dp), tint = semantic.success)
                Text(
                  stringResource(R.string.accounts_api_hash_encrypted, profile.apiHashMasked),
                  style = MaterialTheme.typography.labelSmall,
                  color = semantic.mutedText
                )
              }
            }
            Row {
              if (!profile.isActive) {
                IconButton(onClick = {
                  viewModel.setActiveApiProfile(profile.id)
                  onMessage(resources.getString(R.string.accounts_msg_api_active_updated))
                }) {
                  Icon(Icons.Filled.CheckCircle, contentDescription = stringResource(R.string.accounts_cd_set_active_api))
                }
              }
              IconButton(onClick = { pendingDeleteApi = profile }) {
                Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.accounts_cd_delete_api), tint = semantic.danger)
              }
            }
          }
        }
      }
    }

    // Accounts Section
    item {
      Spacer(modifier = Modifier.height(4.dp))
      SectionHeader(
        title = stringResource(R.string.accounts_section),
        actionLabel = stringResource(R.string.accounts_action_add_slot),
        onActionClick = { showAddAccountDialog = true }
      )
    }

    if (accounts.isEmpty()) {
      item {
        EmptyStatePanel(
          icon = Icons.Filled.AccountCircle,
          title = stringResource(R.string.accounts_empty_title),
          description = stringResource(R.string.accounts_empty_desc),
          actionLabel = stringResource(R.string.accounts_action_add_slot),
          actionTestTag = "accounts_add_slot_button",
          onAction = { showAddAccountDialog = true }
        )
      }
    } else {
      items(accounts, key = { "acct_${it.id}" }) { account ->
        val session = sessions[account.id]
        val connectionState = session?.connectionState ?: account.lastConnectionState
        val isAuthorized = account.authState == AccountAuthState.AUTHORIZED
        val authBadgeText = if (account.authState == AccountAuthState.AWAITING_ENGINE) {
          stringResource(R.string.accounts_auth_preparing)
        } else {
          account.authState.label
        }

        TelemetryCard(modifier = Modifier.testTag("account_card_${account.id}")) {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.Top
            ) {
              Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FlowRow(
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                  verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                  Text(account.label, style = MaterialTheme.typography.titleSmall)
                  if (account.isActive) {
                    StatusPill(text = stringResource(R.string.status_active), tone = PillTone.PRIMARY)
                  }
                  StatusPill(
                    text = stringResource(if (account.useTestDc) R.string.accounts_dc_test else R.string.accounts_dc_standard),
                    tone = if (account.useTestDc) PillTone.WARNING else PillTone.NEUTRAL
                  )
                }

                if (isAuthorized && !account.displayName.isNullOrBlank()) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                  ) {
                    Icon(
                      Icons.Filled.VerifiedUser,
                      contentDescription = null,
                      modifier = Modifier.size(14.dp),
                      tint = semantic.success
                    )
                    Text(
                      text = buildString {
                        append(account.displayName)
                        if (!account.username.isNullOrBlank()) append(" (@${account.username})")
                      },
                      style = MaterialTheme.typography.bodyMedium,
                      color = MaterialTheme.colorScheme.onSurface
                    )
                  }
                  if (account.telegramUserId != null) {
                    Text(
                      text = stringResource(R.string.accounts_id_phone_line, account.telegramUserId, account.maskedPhone),
                      style = MonoDataStyle,
                      color = semantic.mutedText
                    )
                  }
                } else {
                  Text(
                    stringResource(R.string.accounts_phone_line, account.maskedPhone),
                    style = MonoDataStyle,
                    color = semantic.mutedText
                  )
                }

                FlowRow(
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                  verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                  StatusPill(
                    text = connectionState.label,
                    tone = connectionStateTone(connectionState),
                    showDot = true
                  )
                  StatusPill(
                    text = authBadgeText,
                    tone = if (isAuthorized) PillTone.SUCCESS else PillTone.NEUTRAL
                  )
                }
              }

              Row {
                if (!account.isActive) {
                  IconButton(onClick = {
                    viewModel.setActiveAccount(account.id)
                    onMessage(resources.getString(R.string.accounts_msg_account_switched))
                  }) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = stringResource(R.string.accounts_cd_switch_active))
                  }
                }
                IconButton(onClick = { pendingDeleteAccount = account }) {
                  Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.accounts_cd_remove_account), tint = semantic.danger)
                }
              }
            }

            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              if (!isAuthorized) {
                Button(
                  onClick = {
                    activeAuthAccountId = account.id
                    viewModel.connectAccount(account) { res ->
                      res.onFailure { err ->
                        onMessage(err.message ?: resources.getString(R.string.accounts_msg_session_start_failed))
                      }
                    }
                  },
                  modifier = Modifier.testTag("account_signin_button_${account.id}")
                ) {
                  Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(6.dp))
                  Text(stringResource(R.string.accounts_sign_in))
                }
              } else {
                OutlinedButton(
                  onClick = {
                    viewModel.reconnectAccount(account.id) { res ->
                      res.onSuccess { onMessage(resources.getString(R.string.accounts_msg_reconnecting, account.label)) }
                        .onFailure { err -> onMessage(err.message ?: resources.getString(R.string.accounts_msg_reconnect_failed)) }
                    }
                  },
                  modifier = Modifier.testTag("account_reconnect_button_${account.id}")
                ) {
                  Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(6.dp))
                  Text(stringResource(R.string.accounts_reconnect))
                }
                OutlinedButton(
                  onClick = { pendingLogoutAccount = account },
                  modifier = Modifier.testTag("account_logout_button_${account.id}")
                ) {
                  Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(6.dp))
                  Text(stringResource(R.string.accounts_logout))
                }
              }
            }
          }
        }
      }
    }

    // Security Summary Card
    item {
      TelemetryCard {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(18.dp), tint = semantic.success)
          Text(stringResource(R.string.accounts_security_title), style = MaterialTheme.typography.titleSmall)
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
          stringResource(R.string.accounts_security_desc),
          style = MaterialTheme.typography.bodySmall,
          color = semantic.mutedText
        )
      }
    }
  }

  // Active Sign-In Dialog
  activeAuthAccountId?.let { targetId ->
    val targetAccount = accounts.firstOrNull { it.id == targetId }
    if (targetAccount != null) {
      val snapshot = sessions[targetId] ?: TelegramAccountSessionSnapshot(accountId = targetId)
      TelegramAuthDialog(
        account = targetAccount,
        session = snapshot,
        onSubmitPhone = { e164 ->
          viewModel.submitPhone(targetId, e164) { res ->
            res.onFailure { onMessage(it.message ?: resources.getString(R.string.accounts_auth_phone_fail)) }
          }
        },
        onSubmitCode = { code ->
          viewModel.submitCode(targetId, code) { res ->
            res.onFailure { onMessage(it.message ?: resources.getString(R.string.accounts_auth_code_fail)) }
          }
        },
        onResendCode = {
          viewModel.resendCode(targetId) { res ->
            res.onFailure { onMessage(it.message ?: resources.getString(R.string.accounts_auth_resend_fail)) }
          }
        },
        onSubmitPassword = { password ->
          viewModel.submitPassword(targetId, password) { res ->
            res.onFailure { onMessage(it.message ?: resources.getString(R.string.accounts_auth_password_fail)) }
          }
        },
        onSubmitEmailAddress = { email ->
          viewModel.submitEmailAddress(targetId, email) { res ->
            res.onFailure { onMessage(it.message ?: resources.getString(R.string.accounts_auth_email_fail)) }
          }
        },
        onSubmitEmailCode = { code ->
          viewModel.submitEmailCode(targetId, code) { res ->
            res.onFailure { onMessage(it.message ?: resources.getString(R.string.accounts_auth_email_code_fail)) }
          }
        },
        onResendEmailCode = {
          viewModel.resendEmailCode(targetId) { res ->
            res.onFailure { onMessage(it.message ?: resources.getString(R.string.accounts_auth_email_resend_fail)) }
          }
        },
        onResetEmailAddress = {
          viewModel.resetEmailAddress(targetId) { res ->
            res.onFailure { onMessage(it.message ?: resources.getString(R.string.accounts_auth_email_reset_fail)) }
          }
        },
        onRequestQr = {
          viewModel.requestQr(targetId) { res ->
            res.onFailure { onMessage(it.message ?: resources.getString(R.string.accounts_auth_qr_fail)) }
          }
        },
        onCancelQr = {
          viewModel.cancelQr(targetId)
          activeAuthAccountId = null
        },
        onReconnect = {
          viewModel.connectAccount(targetAccount) { res ->
            res.onFailure { onMessage(it.message ?: resources.getString(R.string.accounts_msg_reconnect_failed)) }
          }
        },
        onMessage = onMessage,
        onDismiss = { activeAuthAccountId = null }
      )
    } else {
      activeAuthAccountId = null
    }
  }

  if (showAddApiDialog) {
    AddApiProfileDialog(
      onDismiss = { showAddApiDialog = false },
      onSave = { label, apiId, apiHash ->
        viewModel.saveApiProfile(label, apiId, apiHash) { result ->
          result.onSuccess {
            showAddApiDialog = false
            onMessage(resources.getString(R.string.accounts_msg_api_saved))
          }.onFailure { err ->
            onMessage(err.message ?: resources.getString(R.string.accounts_msg_api_invalid))
          }
        }
      }
    )
  }

  if (showAddAccountDialog) {
    AddAccountSlotDialog(
      activeApiProfileId = apiProfiles.firstOrNull { it.isActive }?.id,
      onDismiss = { showAddAccountDialog = false },
      onSave = { label, phone, profileId, useTestDc ->
        viewModel.createAccountSlot(label, phone, profileId, useTestDc) { result ->
          result.onSuccess {
            showAddAccountDialog = false
            onMessage(resources.getString(R.string.accounts_msg_account_created))
          }.onFailure { err ->
            onMessage(err.message ?: resources.getString(R.string.accounts_msg_account_create_failed))
          }
        }
      }
    )
  }

  pendingDeleteApi?.let { profile ->
    ConfirmActionDialog(
      title = stringResource(R.string.accounts_delete_api_title),
      message = stringResource(R.string.accounts_delete_api_message, profile.label, profile.apiId),
      confirmLabel = stringResource(R.string.action_delete),
      onConfirm = {
        viewModel.deleteApiProfile(profile)
        pendingDeleteApi = null
        onMessage(resources.getString(R.string.accounts_msg_api_deleted))
      },
      onDismiss = { pendingDeleteApi = null }
    )
  }

  pendingLogoutAccount?.let { account ->
    ConfirmActionDialog(
      title = stringResource(R.string.accounts_logout_title),
      message = stringResource(R.string.accounts_logout_message, account.label),
      confirmLabel = stringResource(R.string.accounts_logout),
      onConfirm = {
        viewModel.logoutAccount(account.id) { res ->
          res.onSuccess { onMessage(resources.getString(R.string.accounts_msg_logged_out, account.label)) }
            .onFailure { onMessage(it.message ?: resources.getString(R.string.accounts_msg_logout_error)) }
        }
        pendingLogoutAccount = null
      },
      onDismiss = { pendingLogoutAccount = null }
    )
  }

  pendingDeleteAccount?.let { account ->
    ConfirmActionDialog(
      title = stringResource(R.string.accounts_remove_title),
      message = stringResource(R.string.accounts_remove_message, account.label),
      confirmLabel = stringResource(R.string.action_remove),
      onConfirm = {
        viewModel.deleteAccount(account)
        pendingDeleteAccount = null
        onMessage(resources.getString(R.string.accounts_msg_account_removed))
      },
      onDismiss = { pendingDeleteAccount = null }
    )
  }
}

private fun connectionStateTone(state: TelegramConnectionState): PillTone = when (state) {
  TelegramConnectionState.CONNECTED -> PillTone.SUCCESS
  TelegramConnectionState.INITIALIZING,
  TelegramConnectionState.CONNECTING,
  TelegramConnectionState.RECONNECTING -> PillTone.PRIMARY
  TelegramConnectionState.WAITING_FOR_AUTH -> PillTone.WARNING
  TelegramConnectionState.DISCONNECTED -> PillTone.NEUTRAL
  TelegramConnectionState.FAILED -> PillTone.DANGER
}

@Composable
private fun AddApiProfileDialog(
  onDismiss: () -> Unit,
  onSave: (String, String, String) -> Unit
) {
  val resources = LocalResources.current
  var label by remember { mutableStateOf("") }
  var apiId by remember { mutableStateOf("") }
  var apiHash by remember { mutableStateOf("") }
  var error by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.accounts_dialog_add_api_title), style = MaterialTheme.typography.headlineSmall) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          stringResource(R.string.accounts_dialog_add_api_desc),
          style = MaterialTheme.typography.bodySmall,
          color = ConduitThemeExtras.colors.mutedText
        )
        OutlinedTextField(
          value = label,
          onValueChange = { label = it },
          label = { Text(stringResource(R.string.accounts_dialog_profile_label)) },
          placeholder = { Text(stringResource(R.string.accounts_dialog_profile_placeholder)) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
          value = apiId,
          onValueChange = { apiId = it; error = null },
          label = { Text(stringResource(R.string.accounts_dialog_api_id_label)) },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          modifier = Modifier.fillMaxWidth().testTag("api_id_input")
        )
        OutlinedTextField(
          value = apiHash,
          onValueChange = { apiHash = it; error = null },
          label = { Text(stringResource(R.string.accounts_dialog_api_hash_label)) },
          singleLine = true,
          visualTransformation = PasswordVisualTransformation(),
          isError = error != null,
          supportingText = error?.let { msg -> { Text(msg) } },
          modifier = Modifier.fillMaxWidth().testTag("api_hash_input")
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          if (apiId.isBlank() || apiHash.isBlank()) {
            error = resources.getString(R.string.accounts_dialog_api_error)
          } else {
            onSave(label, apiId, apiHash)
          }
        },
        modifier = Modifier.testTag("save_api_profile_button")
      ) {
        Text(stringResource(R.string.accounts_dialog_encrypt_save))
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
  )
}

@Composable
private fun AddAccountSlotDialog(
  activeApiProfileId: Long?,
  onDismiss: () -> Unit,
  onSave: (String, String, Long?, Boolean) -> Unit
) {
  val resources = LocalResources.current
  var label by remember { mutableStateOf("") }
  var phone by remember { mutableStateOf("") }
  var useTestDc by remember { mutableStateOf(false) }
  var error by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.accounts_dialog_add_account_title), style = MaterialTheme.typography.headlineSmall) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
          value = label,
          onValueChange = { label = it; error = null },
          label = { Text(stringResource(R.string.accounts_dialog_account_label)) },
          placeholder = { Text(stringResource(R.string.accounts_dialog_account_placeholder)) },
          singleLine = true,
          isError = error != null,
          supportingText = error?.let { msg -> { Text(msg) } },
          modifier = Modifier.fillMaxWidth().testTag("account_label_input")
        )
        OutlinedTextField(
          value = phone,
          onValueChange = { phone = it },
          label = { Text(stringResource(R.string.accounts_dialog_phone_hint)) },
          placeholder = { Text(stringResource(R.string.accounts_dialog_phone_placeholder)) },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
          modifier = Modifier.fillMaxWidth()
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.accounts_dialog_test_dc_title), style = MaterialTheme.typography.bodyMedium)
            Text(
              stringResource(R.string.accounts_dialog_test_dc_sub),
              style = MaterialTheme.typography.bodySmall,
              color = ConduitThemeExtras.colors.mutedText
            )
          }
          Switch(
            checked = useTestDc,
            onCheckedChange = { useTestDc = it },
            modifier = Modifier.testTag("account_test_dc_switch")
          )
        }
        Text(
          text = stringResource(
            if (activeApiProfileId != null) R.string.accounts_dialog_linked_api
            else R.string.accounts_dialog_missing_api
          ),
          style = MaterialTheme.typography.bodySmall,
          color = ConduitThemeExtras.colors.mutedText
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          if (label.isBlank()) error = resources.getString(R.string.accounts_dialog_account_error)
          else onSave(label, phone, activeApiProfileId, useTestDc)
        },
        modifier = Modifier.testTag("save_account_slot_button")
      ) {
        Text(stringResource(R.string.accounts_action_add_slot))
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
  )
}

