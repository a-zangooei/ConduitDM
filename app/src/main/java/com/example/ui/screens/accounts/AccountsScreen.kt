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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
        badge = readiness.phaseLabel.uppercase(),
        message = "API ID & API Hash identify your Telegram application (never hardcoded). Each account uses an isolated TDLib database encrypted by a random 32-byte key wrapped with Android Keystore AES-256-GCM."
      )
    }

    // API Credentials Section
    item {
      SectionHeader(
        title = "API Credential Profiles",
        actionLabel = "Add",
        onActionClick = { showAddApiDialog = true }
      )
    }

    if (apiProfiles.isEmpty()) {
      item {
        EmptyStatePanel(
          icon = Icons.Filled.Key,
          title = "No API credentials saved",
          description = "Register your own Telegram API ID and 32-character hex API Hash from my.telegram.org. Values are encrypted at rest and never logged.",
          actionLabel = "Add API Profile",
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
                  StatusPill(text = "ACTIVE", tone = PillTone.SUCCESS, showDot = true)
                }
              }
              Spacer(modifier = Modifier.height(6.dp))
              Text("API ID: ${profile.apiId}", style = MonoDataStyle, color = semantic.mutedText)
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
              ) {
                Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(13.dp), tint = semantic.success)
                Text("Hash: ${profile.apiHashMasked} (Keystore AES-GCM)", style = MaterialTheme.typography.labelSmall, color = semantic.mutedText)
              }
            }
            Row {
              if (!profile.isActive) {
                IconButton(onClick = {
                  viewModel.setActiveApiProfile(profile.id)
                  onMessage("Active API profile updated")
                }) {
                  Icon(Icons.Filled.CheckCircle, contentDescription = "Set active API profile")
                }
              }
              IconButton(onClick = { pendingDeleteApi = profile }) {
                Icon(Icons.Filled.Delete, contentDescription = "Delete API profile", tint = semantic.danger)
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
        title = "Telegram Accounts",
        actionLabel = "Add Account",
        onActionClick = { showAddAccountDialog = true }
      )
    }

    if (accounts.isEmpty()) {
      item {
        EmptyStatePanel(
          icon = Icons.Filled.AccountCircle,
          title = "No Telegram accounts added",
          description = "Create an isolated account profile linked to your API credentials, then sign in with Phone, Code, 2FA, or QR code.",
          actionLabel = "Add Account",
          actionTestTag = "accounts_add_slot_button",
          onAction = { showAddAccountDialog = true }
        )
      }
    } else {
      items(accounts, key = { "acct_${it.id}" }) { account ->
        val session = sessions[account.id]
        val connectionState = session?.connectionState ?: account.lastConnectionState
        val isAuthorized = account.authState == AccountAuthState.AUTHORIZED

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
                    StatusPill(text = "ACTIVE", tone = PillTone.PRIMARY)
                  }
                  StatusPill(
                    text = if (account.useTestDc) "TEST DC" else "PROD DC",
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
                      text = "ID: ${account.telegramUserId} · ${account.maskedPhone}",
                      style = MonoDataStyle,
                      color = semantic.mutedText
                    )
                  }
                } else {
                  Text("Phone: ${account.maskedPhone}", style = MonoDataStyle, color = semantic.mutedText)
                }

                FlowRow(
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                  verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                  StatusPill(
                    text = connectionState.label.uppercase(),
                    tone = connectionStateTone(connectionState),
                    showDot = true
                  )
                  StatusPill(
                    text = account.authState.label.uppercase(),
                    tone = if (isAuthorized) PillTone.SUCCESS else PillTone.NEUTRAL
                  )
                }
              }

              Row {
                if (!account.isActive) {
                  IconButton(onClick = {
                    viewModel.setActiveAccount(account.id)
                    onMessage("Switched active Telegram account")
                  }) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = "Switch active account")
                  }
                }
                IconButton(onClick = { pendingDeleteAccount = account }) {
                  Icon(Icons.Filled.Delete, contentDescription = "Remove account", tint = semantic.danger)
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
                        onMessage(err.message ?: "Unable to start TDLib session")
                      }
                    }
                  },
                  modifier = Modifier.testTag("account_signin_button_${account.id}")
                ) {
                  Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(6.dp))
                  Text("Sign In")
                }
              } else {
                OutlinedButton(
                  onClick = {
                    viewModel.reconnectAccount(account.id) { res ->
                      res.onSuccess { onMessage("Reconnecting ${account.label}…") }
                        .onFailure { err -> onMessage(err.message ?: "Reconnect failed") }
                    }
                  },
                  modifier = Modifier.testTag("account_reconnect_button_${account.id}")
                ) {
                  Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(6.dp))
                  Text("Reconnect")
                }
                OutlinedButton(
                  onClick = { pendingLogoutAccount = account },
                  modifier = Modifier.testTag("account_logout_button_${account.id}")
                ) {
                  Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(6.dp))
                  Text("Logout")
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
          Text("Session Security & Isolation", style = MaterialTheme.typography.titleSmall)
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
          "Every account runs inside its own no-backup directory with a distinct Keystore-wrapped database key. Verification codes, 2FA passwords, API hashes, and QR tokens are never logged.",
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
            res.onFailure { onMessage(it.message ?: "Phone submission failed") }
          }
        },
        onSubmitCode = { code ->
          viewModel.submitCode(targetId, code) { res ->
            res.onFailure { onMessage(it.message ?: "Code verification failed") }
          }
        },
        onResendCode = {
          viewModel.resendCode(targetId) { res ->
            res.onFailure { onMessage(it.message ?: "Resend failed") }
          }
        },
        onSubmitPassword = { password ->
          viewModel.submitPassword(targetId, password) { res ->
            res.onFailure { onMessage(it.message ?: "Password check failed") }
          }
        },
        onSubmitEmailAddress = { email ->
          viewModel.submitEmailAddress(targetId, email) { res ->
            res.onFailure { onMessage(it.message ?: "Email submission failed") }
          }
        },
        onSubmitEmailCode = { code ->
          viewModel.submitEmailCode(targetId, code) { res ->
            res.onFailure { onMessage(it.message ?: "Email code verification failed") }
          }
        },
        onResendEmailCode = {
          viewModel.resendEmailCode(targetId) { res ->
            res.onFailure { onMessage(it.message ?: "Resending email code failed") }
          }
        },
        onResetEmailAddress = {
          viewModel.resetEmailAddress(targetId) { res ->
            res.onFailure { onMessage(it.message ?: "Resetting email address failed") }
          }
        },
        onRequestQr = {
          viewModel.requestQr(targetId) { res ->
            res.onFailure { onMessage(it.message ?: "QR login request failed") }
          }
        },
        onCancelQr = {
          viewModel.cancelQr(targetId)
          activeAuthAccountId = null
        },
        onReconnect = {
          viewModel.connectAccount(targetAccount) { res ->
            res.onFailure { onMessage(it.message ?: "Reconnect failed") }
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
            onMessage("API profile encrypted & saved")
          }.onFailure { err ->
            onMessage(err.message ?: "Invalid API credentials")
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
            onMessage("Account created — tap Sign In to authenticate")
          }.onFailure { err ->
            onMessage(err.message ?: "Could not create account")
          }
        }
      }
    )
  }

  pendingDeleteApi?.let { profile ->
    ConfirmActionDialog(
      title = "Delete API profile?",
      message = "Remove encrypted credentials '${profile.label}' (API ID ${profile.apiId})?",
      confirmLabel = "Delete",
      onConfirm = {
        viewModel.deleteApiProfile(profile)
        pendingDeleteApi = null
        onMessage("API profile deleted")
      },
      onDismiss = { pendingDeleteApi = null }
    )
  }

  pendingLogoutAccount?.let { account ->
    ConfirmActionDialog(
      title = "Log out account?",
      message = "Sign out '${account.label}' from Telegram and wipe its local encrypted session database?",
      confirmLabel = "Logout",
      onConfirm = {
        viewModel.logoutAccount(account.id) { res ->
          res.onSuccess { onMessage("Logged out and wiped session for ${account.label}") }
            .onFailure { onMessage(it.message ?: "Logout encountered an error") }
        }
        pendingLogoutAccount = null
      },
      onDismiss = { pendingLogoutAccount = null }
    )
  }

  pendingDeleteAccount?.let { account ->
    ConfirmActionDialog(
      title = "Remove account?",
      message = "Log out and remove '${account.label}' along with its isolated local session?",
      confirmLabel = "Remove",
      onConfirm = {
        viewModel.deleteAccount(account)
        pendingDeleteAccount = null
        onMessage("Account removed")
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
  var label by remember { mutableStateOf("") }
  var apiId by remember { mutableStateOf("") }
  var apiHash by remember { mutableStateOf("") }
  var error by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Add API Credentials", style = MaterialTheme.typography.headlineSmall) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          "Your API ID and API Hash identify this Telegram application. They are obtained from my.telegram.org and encrypted with Android Keystore AES-256-GCM before storage.",
          style = MaterialTheme.typography.bodySmall,
          color = ConduitThemeExtras.colors.mutedText
        )
        OutlinedTextField(
          value = label,
          onValueChange = { label = it },
          label = { Text("Profile label") },
          placeholder = { Text("e.g., Personal App") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
          value = apiId,
          onValueChange = { apiId = it; error = null },
          label = { Text("API ID (integer) *") },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          modifier = Modifier.fillMaxWidth().testTag("api_id_input")
        )
        OutlinedTextField(
          value = apiHash,
          onValueChange = { apiHash = it; error = null },
          label = { Text("API Hash (32-char hex) *") },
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
            error = "Both API ID and 32-char hex API Hash are required."
          } else {
            onSave(label, apiId, apiHash)
          }
        },
        modifier = Modifier.testTag("save_api_profile_button")
      ) {
        Text("Encrypt & Save")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
  )
}

@Composable
private fun AddAccountSlotDialog(
  activeApiProfileId: Long?,
  onDismiss: () -> Unit,
  onSave: (String, String, Long?, Boolean) -> Unit
) {
  var label by remember { mutableStateOf("") }
  var phone by remember { mutableStateOf("") }
  var useTestDc by remember { mutableStateOf(false) }
  var error by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Add Telegram Account", style = MaterialTheme.typography.headlineSmall) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
          value = label,
          onValueChange = { label = it; error = null },
          label = { Text("Account label *") },
          placeholder = { Text("e.g., Archive Account") },
          singleLine = true,
          isError = error != null,
          supportingText = error?.let { msg -> { Text(msg) } },
          modifier = Modifier.fillMaxWidth().testTag("account_label_input")
        )
        OutlinedTextField(
          value = phone,
          onValueChange = { phone = it },
          label = { Text("Phone hint (optional, masked)") },
          placeholder = { Text("+1...") },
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
            Text("Use Telegram Test DC", style = MaterialTheme.typography.bodyMedium)
            Text(
              "Off = Production DCs (recommended)",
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
          text = if (activeApiProfileId != null) {
            "Linked to active API credential profile."
          } else {
            "Tip: Add an API credential profile first before signing in."
          },
          style = MaterialTheme.typography.bodySmall,
          color = ConduitThemeExtras.colors.mutedText
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          if (label.isBlank()) error = "Account label is required."
          else onSave(label, phone, activeApiProfileId, useTestDc)
        },
        modifier = Modifier.testTag("save_account_slot_button")
      ) {
        Text("Add Account")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
  )
}

