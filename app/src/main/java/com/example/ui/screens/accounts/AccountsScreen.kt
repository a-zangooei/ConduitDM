package com.example.ui.screens.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import com.example.domain.model.ApiCredentialProfile
import com.example.domain.model.TelegramAccountModel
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

@Composable
fun AccountsScreen(
  viewModel: AccountsViewModel,
  onMessage: (String) -> Unit,
  modifier: Modifier = Modifier
) {
  val apiProfiles by viewModel.apiProfiles.collectAsStateWithLifecycle()
  val accounts by viewModel.accounts.collectAsStateWithLifecycle()
  val readiness by viewModel.engineReadiness.collectAsStateWithLifecycle()

  var showAddApiDialog by remember { mutableStateOf(false) }
  var showAddAccountDialog by remember { mutableStateOf(false) }
  var pendingDeleteApi by remember { mutableStateOf<ApiCredentialProfile?>(null) }
  var pendingDeleteAccount by remember { mutableStateOf<TelegramAccountModel?>(null) }

  val semantic = ConduitThemeExtras.colors

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    item {
      PhaseNoticeBanner(
        badge = readiness.phaseLabel.uppercase(),
        message = "API ID & API Hash are application credentials encrypted with Android Keystore AES-256-GCM. Phone, SMS code, QR, and 2FA sign-in activate when TDLib links in Phase 2."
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
        title = "Telegram Account Slots",
        actionLabel = "Add Slot",
        onActionClick = { showAddAccountDialog = true }
      )
    }

    if (accounts.isEmpty()) {
      item {
        EmptyStatePanel(
          icon = Icons.Filled.AccountCircle,
          title = "No account slots created",
          description = "Prepare isolated multi-account slots linked to an API profile. Live Phone, Code, QR, and 2FA authentication binds in Phase 2.",
          actionLabel = "Create Account Slot",
          actionTestTag = "accounts_add_slot_button",
          onAction = { showAddAccountDialog = true }
        )
      }
    } else {
      items(accounts, key = { "acct_${it.id}" }) { account ->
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
                Text(account.label, style = MaterialTheme.typography.titleSmall)
                if (account.isActive) {
                  StatusPill(text = "SELECTED", tone = PillTone.PRIMARY)
                }
              }
              Spacer(modifier = Modifier.height(4.dp))
              Text("Phone: ${account.maskedPhone}", style = MonoDataStyle, color = semantic.mutedText)
              Spacer(modifier = Modifier.height(6.dp))
              StatusPill(text = account.authState.label.uppercase(), tone = PillTone.WARNING)
            }
            Row {
              if (!account.isActive) {
                IconButton(onClick = {
                  viewModel.setActiveAccount(account.id)
                  onMessage("Switched active account slot")
                }) {
                  Icon(Icons.Filled.CheckCircle, contentDescription = "Switch active account")
                }
              }
              IconButton(onClick = { pendingDeleteAccount = account }) {
                Icon(Icons.Filled.Delete, contentDescription = "Remove account slot", tint = semantic.danger)
              }
            }
          }
        }
      }
    }

    // Auth Methods Blueprint Card
    item {
      TelemetryCard {
        Text("Supported Login Flows (Phase 2 TDLib)", style = MaterialTheme.typography.titleSmall)
        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(
            onClick = { onMessage("Phone + code login activates in Phase 2 with TDLib") },
            modifier = Modifier.weight(1f)
          ) {
            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Phone / 2FA")
          }
          OutlinedButton(
            onClick = { onMessage("QR authentication activates in Phase 2 with TDLib") },
            modifier = Modifier.weight(1f)
          ) {
            Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("QR Login")
          }
        }
      }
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
      onSave = { label, phone, profileId ->
        viewModel.createAccountSlot(label, phone, profileId) { result ->
          result.onSuccess {
            showAddAccountDialog = false
            onMessage("Account slot created")
          }.onFailure { err ->
            onMessage(err.message ?: "Could not create account slot")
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

  pendingDeleteAccount?.let { account ->
    ConfirmActionDialog(
      title = "Remove account slot?",
      message = "Remove account slot '${account.label}'?",
      confirmLabel = "Remove",
      onConfirm = {
        viewModel.deleteAccount(account)
        pendingDeleteAccount = null
        onMessage("Account slot removed")
      },
      onDismiss = { pendingDeleteAccount = null }
    )
  }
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
          "Your API Hash is encrypted with Android Keystore AES-256-GCM before storage.",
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
  onSave: (String, String, Long?) -> Unit
) {
  var label by remember { mutableStateOf("") }
  var phone by remember { mutableStateOf("") }
  var error by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Create Account Slot", style = MaterialTheme.typography.headlineSmall) },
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
          label = { Text("Phone number (optional, masked)") },
          placeholder = { Text("+1...") },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
          modifier = Modifier.fillMaxWidth()
        )
        Text(
          text = if (activeApiProfileId != null) "Linked to active API credential profile." else "Tip: Add an API credential profile first before Phase 2 login.",
          style = MaterialTheme.typography.bodySmall,
          color = ConduitThemeExtras.colors.mutedText
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          if (label.isBlank()) error = "Account label is required."
          else onSave(label, phone, activeApiProfileId)
        },
        modifier = Modifier.testTag("save_account_slot_button")
      ) {
        Text("Create Slot")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
  )
}
