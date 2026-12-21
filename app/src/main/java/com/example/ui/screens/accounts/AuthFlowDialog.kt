package com.example.ui.screens.accounts

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.domain.model.TelegramAccountModel
import com.example.domain.model.TelegramAccountSessionSnapshot
import com.example.domain.model.TelegramAuthStep
import com.example.domain.util.CountryCodeCatalog
import com.example.domain.util.CountryCodeOption
import com.example.domain.util.QrMatrixEncoder
import com.example.ui.components.PhaseNoticeBanner
import com.example.ui.components.PillTone
import com.example.ui.components.StatusPill
import com.example.ui.theme.ConduitThemeExtras
import com.example.ui.theme.MonoDataStyle
import kotlinx.coroutines.delay

@Composable
fun TelegramAuthDialog(
  account: TelegramAccountModel,
  session: TelegramAccountSessionSnapshot,
  onSubmitPhone: (String) -> Unit,
  onSubmitCode: (String) -> Unit,
  onResendCode: () -> Unit,
  onSubmitPassword: (String) -> Unit,
  onSubmitEmailAddress: (String) -> Unit = {},
  onSubmitEmailCode: (String) -> Unit = {},
  onResendEmailCode: () -> Unit = {},
  onResetEmailAddress: () -> Unit = {},
  onRequestQr: () -> Unit,
  onCancelQr: () -> Unit,
  onReconnect: () -> Unit,
  onMessage: (String) -> Unit,
  onDismiss: () -> Unit
) {
  val context = LocalContext.current
  val semantic = ConduitThemeExtras.colors

  var rateLimitSecondsLeft by remember(session.rateLimitUntilMillis) { mutableIntStateOf(0) }
  LaunchedEffect(session.rateLimitUntilMillis) {
    val until = session.rateLimitUntilMillis ?: return@LaunchedEffect
    while (true) {
      val left = ((until - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)
      rateLimitSecondsLeft = left
      if (left <= 0) break
      delay(1000L)
    }
  }

  // Auto-dismiss cleanly once authorized
  LaunchedEffect(session.authStep) {
    val step = session.authStep
    if (step is TelegramAuthStep.Authorized) {
      onMessage("Signed in as ${step.profile.displayName}")
      onDismiss()
    }
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Column {
        Text("Sign In · ${account.label}", style = MaterialTheme.typography.headlineSmall)
        Spacer(modifier = Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          StatusPill(
            text = session.connectionState.label.uppercase(),
            tone = PillTone.PRIMARY,
            showDot = true
          )
          StatusPill(
            text = if (account.useTestDc) "TEST DC" else "PROD DC",
            tone = if (account.useTestDc) PillTone.WARNING else PillTone.NEUTRAL
          )
        }
      }
    },
    text = {
      Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        session.activeError?.let { err ->
          val msg = if (rateLimitSecondsLeft > 0) {
            "Rate limited by Telegram. Retry in ${rateLimitSecondsLeft}s."
          } else err.message
          PhaseNoticeBanner(badge = err.kind.label.uppercase(), message = msg, tone = PillTone.DANGER)
        }

        when (val step = session.authStep) {
          TelegramAuthStep.Idle, TelegramAuthStep.Initializing -> {
            Column(
              modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
              CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
              Text(
                "Initializing isolated TDLib session…",
                style = MaterialTheme.typography.bodyMedium,
                color = semantic.mutedText,
                textAlign = TextAlign.Center
              )
            }
          }

          TelegramAuthStep.WaitPhoneNumber -> {
            PhoneEntryContent(
              isBusy = session.isBusy || rateLimitSecondsLeft > 0,
              onSubmitPhone = onSubmitPhone,
              onRequestQr = onRequestQr,
              onValidationError = onMessage
            )
          }

          is TelegramAuthStep.WaitCode -> {
            CodeEntryContent(
              step = step,
              isBusy = session.isBusy || rateLimitSecondsLeft > 0,
              onSubmitCode = onSubmitCode,
              onResendCode = onResendCode
            )
          }

          is TelegramAuthStep.WaitQrCode -> {
            QrLoginContent(
              step = step,
              isBusy = session.isBusy,
              onRefresh = onRequestQr,
              onCopyLink = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Telegram Login Link", step.link))
                onMessage("Login link copied")
              },
              onCancel = onCancelQr
            )
          }

          is TelegramAuthStep.WaitPassword -> {
            PasswordEntryContent(
              step = step,
              isBusy = session.isBusy || rateLimitSecondsLeft > 0,
              onSubmitPassword = onSubmitPassword
            )
          }

          is TelegramAuthStep.WaitEmailAddress -> {
            EmailAddressEntryContent(
              step = step,
              isBusy = session.isBusy || rateLimitSecondsLeft > 0,
              onSubmitEmail = onSubmitEmailAddress,
              onValidationError = onMessage
            )
          }

          is TelegramAuthStep.WaitEmailCode -> {
            EmailCodeEntryContent(
              step = step,
              isBusy = session.isBusy || rateLimitSecondsLeft > 0,
              onSubmitCode = onSubmitEmailCode,
              onResendCode = onResendEmailCode,
              onResetEmail = onResetEmailAddress
            )
          }

          is TelegramAuthStep.Failed -> {
            Button(onClick = onReconnect, modifier = Modifier.fillMaxWidth()) {
              Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Retry Connection")
            }
          }

          is TelegramAuthStep.Authorized -> {
            Text("Authorized as ${step.profile.displayName}.", style = MaterialTheme.typography.bodyMedium)
          }

          TelegramAuthStep.LoggingOut, TelegramAuthStep.Closed -> {
            Text("Session closed.", style = MaterialTheme.typography.bodyMedium, color = semantic.mutedText)
          }
        }
      }
    },
    confirmButton = {},
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Close") }
    }
  )
}

@Composable
private fun PhoneEntryContent(
  isBusy: Boolean,
  onSubmitPhone: (String) -> Unit,
  onRequestQr: () -> Unit,
  onValidationError: (String) -> Unit
) {
  var selectedCountry by remember { mutableStateOf(CountryCodeCatalog.entries.first()) }
  var showCountryPicker by remember { mutableStateOf(false) }
  var localNumber by remember { mutableStateOf("") }

  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text(
      "Choose your country code and enter your Telegram phone number, or switch to QR code sign-in.",
      style = MaterialTheme.typography.bodySmall,
      color = ConduitThemeExtras.colors.mutedText
    )
    OutlinedButton(
      onClick = { showCountryPicker = true },
      modifier = Modifier.fillMaxWidth().testTag("auth_country_picker_button")
    ) {
      Text("${selectedCountry.name} (${selectedCountry.dialCode})")
    }
    OutlinedTextField(
      value = localNumber,
      onValueChange = { localNumber = it.filter { ch -> ch.isDigit() || ch == ' ' || ch == '-' } },
      label = { Text("Phone number") },
      placeholder = { Text("555 123 4567") },
      leadingIcon = { Icon(Icons.Filled.Phone, contentDescription = null) },
      singleLine = true,
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
      modifier = Modifier.fillMaxWidth().testTag("auth_phone_input")
    )
    Button(
      onClick = {
        CountryCodeCatalog.normalizePhone(selectedCountry.dialCode, localNumber)
          .onSuccess { e164 -> onSubmitPhone(e164) }
          .onFailure { err -> onValidationError(err.message ?: "Invalid phone number") }
      },
      enabled = !isBusy,
      modifier = Modifier.fillMaxWidth().testTag("auth_send_code_button")
    ) {
      if (isBusy) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
      else Text("Continue with Phone")
    }
    OutlinedButton(
      onClick = onRequestQr,
      enabled = !isBusy,
      modifier = Modifier.fillMaxWidth().testTag("auth_switch_qr_button")
    ) {
      Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
      Spacer(Modifier.width(6.dp))
      Text("Sign In with QR Code")
    }
  }

  if (showCountryPicker) {
    CountryCodePickerDialog(
      onSelect = {
        selectedCountry = it
        showCountryPicker = false
      },
      onDismiss = { showCountryPicker = false }
    )
  }
}

@Composable
private fun CountryCodePickerDialog(
  onSelect: (CountryCodeOption) -> Unit,
  onDismiss: () -> Unit
) {
  var query by remember { mutableStateOf("") }
  val matches = remember(query) {
    CountryCodeCatalog.entries.filter {
      query.isBlank() ||
        it.name.contains(query, ignoreCase = true) ||
        it.dialCode.contains(query) ||
        it.iso.contains(query, ignoreCase = true)
    }
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Select Country", style = MaterialTheme.typography.headlineSmall) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = query,
          onValueChange = { query = it },
          placeholder = { Text("Search country or code") },
          leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth()
        )
        LazyColumn(modifier = Modifier.height(260.dp)) {
          items(matches, key = { it.iso }) { option ->
            Surface(
              onClick = { onSelect(option) },
              modifier = Modifier.fillMaxWidth()
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Text(option.name, style = MaterialTheme.typography.bodyMedium)
                Text(option.dialCode, style = MonoDataStyle, color = MaterialTheme.colorScheme.primary)
              }
            }
          }
        }
      }
    },
    confirmButton = {},
    dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
  )
}

@Composable
private fun CodeEntryContent(
  step: TelegramAuthStep.WaitCode,
  isBusy: Boolean,
  onSubmitCode: (String) -> Unit,
  onResendCode: () -> Unit
) {
  var code by remember { mutableStateOf("") }
  var resendLeft by remember(step.resendTimeoutSeconds, step.deliveryChannel) {
    mutableIntStateOf(step.resendTimeoutSeconds.coerceAtLeast(0))
  }

  LaunchedEffect(step.resendTimeoutSeconds, step.deliveryChannel) {
    while (resendLeft > 0) {
      delay(1000L)
      resendLeft--
    }
  }

  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    PhaseNoticeBanner(
      badge = step.deliveryChannel.label.uppercase(),
      message = "${step.deliveryChannel.instruction} (${step.maskedPhone})",
      tone = PillTone.PRIMARY
    )
    OutlinedTextField(
      value = code,
      onValueChange = { input -> code = input.filter { it.isDigit() }.take(8) },
      label = { Text("Verification code (${step.codeLength} digits)") },
      singleLine = true,
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
      modifier = Modifier.fillMaxWidth().testTag("auth_code_input")
    )
    Button(
      onClick = { onSubmitCode(code) },
      enabled = !isBusy && code.length >= 4,
      modifier = Modifier.fillMaxWidth().testTag("auth_verify_code_button")
    ) {
      if (isBusy) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
      else Text("Verify Code")
    }
    if (step.nextDeliveryChannel != null || resendLeft > 0) {
      OutlinedButton(
        onClick = onResendCode,
        enabled = !isBusy && resendLeft == 0,
        modifier = Modifier.fillMaxWidth().testTag("auth_resend_code_button")
      ) {
        Text(
          if (resendLeft > 0) "Resend available in ${resendLeft}s"
          else "Resend via ${step.nextDeliveryChannel?.label ?: "alternate channel"}"
        )
      }
    }
  }
}

@Composable
private fun QrLoginContent(
  step: TelegramAuthStep.WaitQrCode,
  isBusy: Boolean,
  onRefresh: () -> Unit,
  onCopyLink: () -> Unit,
  onCancel: () -> Unit
) {
  val qrResult = remember(step.link) { QrMatrixEncoder.encode(step.link, preferredSize = 64) }
  var secondsLeft by remember(step.expiresAtMillis) {
    mutableIntStateOf(((step.expiresAtMillis - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0))
  }

  LaunchedEffect(step.expiresAtMillis) {
    while (secondsLeft > 0) {
      delay(1000L)
      secondsLeft = ((step.expiresAtMillis - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)
    }
  }

  Column(
    modifier = Modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    Text(
      "On another logged-in Telegram device, open Settings → Devices → Link Desktop Device and scan this code.",
      style = MaterialTheme.typography.bodySmall,
      color = ConduitThemeExtras.colors.mutedText,
      textAlign = TextAlign.Center
    )

    // Always render QR on pure white quiet zone for reliable scanning in dark and light themes
    Box(
      modifier = Modifier
        .size(208.dp)
        .clip(RoundedCornerShape(14.dp))
        .background(Color.White)
        .padding(12.dp)
        .semantics { contentDescription = "Telegram login QR code" },
      contentAlignment = Alignment.Center
    ) {
      val matrix = qrResult.getOrNull()
      if (matrix != null) {
        Canvas(modifier = Modifier.fillMaxWidth().aspectRatio(1f)) {
          val cell = size.width / matrix.size.toFloat()
          for (y in 0 until matrix.size) {
            for (x in 0 until matrix.size) {
              if (matrix.isDark(x, y)) {
                drawRect(
                  color = Color.Black,
                  topLeft = Offset(x * cell, y * cell),
                  size = Size(cell + 0.5f, cell + 0.5f)
                )
              }
            }
          }
        }
      } else {
        Text("Unable to render QR", style = MaterialTheme.typography.bodySmall, color = Color.Black)
      }
    }

    StatusPill(
      text = if (secondsLeft > 0) "EXPIRES IN ${secondsLeft}S" else "QR EXPIRED — REFRESH",
      tone = if (secondsLeft > 5) PillTone.PRIMARY else PillTone.WARNING
    )

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      OutlinedButton(
        onClick = onRefresh,
        enabled = !isBusy,
        modifier = Modifier.weight(1f).testTag("auth_qr_refresh_button")
      ) {
        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text("Refresh")
      }
      OutlinedButton(
        onClick = onCopyLink,
        modifier = Modifier.weight(1f).testTag("auth_qr_copy_button")
      ) {
        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text("Copy")
      }
    }
    TextButton(
      onClick = onCancel,
      modifier = Modifier.testTag("auth_qr_cancel_button")
    ) {
      Text("Cancel QR Login")
    }
  }
}

@Composable
private fun PasswordEntryContent(
  step: TelegramAuthStep.WaitPassword,
  isBusy: Boolean,
  onSubmitPassword: (String) -> Unit
) {
  var password by remember { mutableStateOf("") }

  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text(
      "Two-step verification is enabled on this Telegram account.",
      style = MaterialTheme.typography.bodySmall,
      color = ConduitThemeExtras.colors.mutedText
    )
    if (step.passwordHint.isNotBlank()) {
      StatusPill(text = "HINT: ${step.passwordHint}", tone = PillTone.NEUTRAL)
    }
    OutlinedTextField(
      value = password,
      onValueChange = { password = it },
      label = { Text("2FA Cloud Password") },
      leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
      singleLine = true,
      visualTransformation = PasswordVisualTransformation(),
      modifier = Modifier.fillMaxWidth().testTag("auth_password_input")
    )
    Button(
      onClick = { onSubmitPassword(password) },
      enabled = !isBusy && password.isNotEmpty(),
      modifier = Modifier.fillMaxWidth().testTag("auth_verify_password_button")
    ) {
      if (isBusy) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
      else Text("Unlock Account")
    }
  }
}

@Composable
private fun EmailAddressEntryContent(
  step: TelegramAuthStep.WaitEmailAddress,
  isBusy: Boolean,
  onSubmitEmail: (String) -> Unit,
  onValidationError: (String) -> Unit
) {
  var email by remember { mutableStateOf("") }

  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    PhaseNoticeBanner(
      badge = "EMAIL REQUIRED",
      message = buildString {
        append("Telegram requires linking or confirming an email address to receive your login code.")
        if (step.allowGoogleId || step.allowAppleId) {
          append(" Enter an accessible email address below.")
        }
      },
      tone = PillTone.PRIMARY
    )
    OutlinedTextField(
      value = email,
      onValueChange = { email = it.trim() },
      label = { Text("Email address") },
      placeholder = { Text("name@example.com") },
      leadingIcon = { Icon(Icons.Filled.Email, contentDescription = null) },
      singleLine = true,
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
      modifier = Modifier.fillMaxWidth().testTag("auth_email_input")
    )
    Button(
      onClick = {
        val clean = email.trim()
        if (!clean.contains("@") || !clean.substringAfter("@").contains(".")) {
          onValidationError("Enter a valid email address.")
        } else {
          onSubmitEmail(clean)
        }
      },
      enabled = !isBusy && email.contains("@"),
      modifier = Modifier.fillMaxWidth().testTag("auth_submit_email_button")
    ) {
      if (isBusy) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
      else Text("Send Verification Code")
    }
  }
}

@Composable
private fun EmailCodeEntryContent(
  step: TelegramAuthStep.WaitEmailCode,
  isBusy: Boolean,
  onSubmitCode: (String) -> Unit,
  onResendCode: () -> Unit,
  onResetEmail: () -> Unit
) {
  var code by remember(step.emailPattern) { mutableStateOf("") }
  var resetLeft by remember(step.canResetEmail, step.resetAvailableInSeconds) {
    mutableIntStateOf(if (step.canResetEmail) 0 else step.resetAvailableInSeconds.coerceAtLeast(0))
  }

  LaunchedEffect(step.canResetEmail, step.resetAvailableInSeconds) {
    while (resetLeft > 0) {
      delay(1000L)
      resetLeft--
    }
  }

  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    val targetLabel = step.emailPattern.ifBlank { "your email address" }
    PhaseNoticeBanner(
      badge = "EMAIL CODE",
      message = "Enter the ${step.codeLength}-digit verification code sent to $targetLabel.",
      tone = PillTone.PRIMARY
    )
    OutlinedTextField(
      value = code,
      onValueChange = { input ->
        code = input.filter { !it.isWhitespace() }.take(step.codeLength.coerceIn(6, 12))
      },
      label = { Text("Email verification code (${step.codeLength} digits)") },
      leadingIcon = { Icon(Icons.Filled.Email, contentDescription = null) },
      singleLine = true,
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
      modifier = Modifier.fillMaxWidth().testTag("auth_email_code_input")
    )
    Button(
      onClick = { onSubmitCode(code) },
      enabled = !isBusy && code.length >= 4,
      modifier = Modifier.fillMaxWidth().testTag("auth_verify_email_code_button")
    ) {
      if (isBusy) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
      else Text("Verify Email Code")
    }
    OutlinedButton(
      onClick = onResendCode,
      enabled = !isBusy,
      modifier = Modifier.fillMaxWidth().testTag("auth_resend_email_code_button")
    ) {
      Text("Resend Email Code")
    }
    TextButton(
      onClick = onResetEmail,
      enabled = !isBusy && (step.canResetEmail || resetLeft == 0),
      modifier = Modifier.fillMaxWidth().testTag("auth_reset_email_button")
    ) {
      Text(
        when {
          !step.canResetEmail && resetLeft > 0 -> "Reset email available in ${resetLeft}s"
          step.canResetEmail && step.resetAvailableInSeconds > 0 ->
            "Change / Reset Email (${step.resetAvailableInSeconds}s reset wait)"
          else -> "Change / Reset Email"
        }
      )
    }
  }
}
