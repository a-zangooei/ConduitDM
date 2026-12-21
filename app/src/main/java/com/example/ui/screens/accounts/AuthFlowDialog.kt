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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.domain.model.TelegramAccountModel
import com.example.domain.model.TelegramAccountSessionSnapshot
import com.example.domain.model.TelegramAuthStep
import com.example.domain.util.AuthFormValidator
import com.example.domain.util.CountryCodeCatalog
import com.example.domain.util.CountryCodeOption
import com.example.domain.util.QrMatrixEncoder
import com.example.ui.components.PhaseNoticeBanner
import com.example.ui.components.PillTone
import com.example.ui.components.StatusPill
import com.example.ui.theme.ConduitThemeExtras
import com.example.ui.theme.MonoDataStyle
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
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
        .testTag("auth_modal_sheet"),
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
              Column {
                Text(
                  text = "Sign In · ${account.label}",
                  style = MaterialTheme.typography.titleLarge,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis
                )
              }
            },
            navigationIcon = {
              IconButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("auth_close_button")
              ) {
                Icon(
                  imageVector = Icons.Filled.Close,
                  contentDescription = "Close sign-in"
                )
              }
            },
            colors = TopAppBarDefaults.topAppBarColors(
              containerColor = MaterialTheme.colorScheme.surface
            )
          )
        }
      ) { innerPadding ->
        Box(
          modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding),
          contentAlignment = Alignment.TopCenter
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .widthIn(max = 560.dp)
              .verticalScroll(rememberScrollState())
              .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
          ) {
            Row(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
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

            session.activeError?.let { err ->
              val msg = if (rateLimitSecondsLeft > 0) {
                "Rate limited by Telegram. Retry in ${rateLimitSecondsLeft}s."
              } else err.message
              PhaseNoticeBanner(badge = err.kind.label.uppercase(), message = msg, tone = PillTone.DANGER)
            }

            if (rateLimitSecondsLeft > 0 && session.activeError == null) {
              PhaseNoticeBanner(
                badge = "COOLDOWN",
                message = "Please wait ${rateLimitSecondsLeft}s before submitting again.",
                tone = PillTone.WARNING
              )
            }

            when (val step = session.authStep) {
              TelegramAuthStep.Idle, TelegramAuthStep.Initializing -> {
                Column(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 24.dp),
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                  CircularProgressIndicator(modifier = Modifier.size(36.dp), strokeWidth = 3.dp)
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
                  onRequestQr = onRequestQr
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
                  isBusy = session.isBusy || rateLimitSecondsLeft > 0,
                  onSubmitEmail = onSubmitEmailAddress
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
                Button(
                  onClick = onReconnect,
                  modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("auth_reconnect_button")
                ) {
                  Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                  Spacer(Modifier.width(6.dp))
                  Text("Retry Connection")
                }
              }

              is TelegramAuthStep.Authorized -> {
                Text(
                  "Authorized as ${step.profile.displayName}.",
                  style = MaterialTheme.typography.bodyMedium
                )
              }

              TelegramAuthStep.LoggingOut, TelegramAuthStep.Closed -> {
                Text(
                  "Session closed.",
                  style = MaterialTheme.typography.bodyMedium,
                  color = semantic.mutedText
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun PhoneEntryContent(
  isBusy: Boolean,
  onSubmitPhone: (String) -> Unit,
  onRequestQr: () -> Unit
) {
  val focusManager = LocalFocusManager.current
  var selectedCountry by remember { mutableStateOf(CountryCodeCatalog.entries.first()) }
  var showCountryPicker by remember { mutableStateOf(false) }
  var localNumber by remember { mutableStateOf("") }
  var phoneError by remember { mutableStateOf<String?>(null) }

  val submit = {
    if (!isBusy) {
      focusManager.clearFocus()
      CountryCodeCatalog.normalizePhone(selectedCountry.dialCode, localNumber)
        .onSuccess { e164 ->
          phoneError = null
          onSubmitPhone(e164)
        }
        .onFailure { err ->
          phoneError = err.message ?: "Enter a valid phone number."
        }
    }
  }

  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(
      "Choose your country code and enter your Telegram phone number, or switch to QR code sign-in.",
      style = MaterialTheme.typography.bodyMedium,
      color = ConduitThemeExtras.colors.mutedText
    )
    OutlinedButton(
      onClick = { showCountryPicker = true },
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .testTag("auth_country_picker_button")
    ) {
      Text("${selectedCountry.name} (${selectedCountry.dialCode})")
    }
    OutlinedTextField(
      value = localNumber,
      onValueChange = {
        localNumber = it.filter { ch -> ch.isDigit() || ch == ' ' || ch == '-' }
        phoneError = null
      },
      label = { Text("Phone number") },
      placeholder = { Text("555 123 4567") },
      leadingIcon = { Icon(Icons.Filled.Phone, contentDescription = null) },
      isError = phoneError != null,
      supportingText = {
        Text(phoneError ?: "Include area code without the leading country code.")
      },
      singleLine = true,
      keyboardOptions = KeyboardOptions(
        keyboardType = KeyboardType.Phone,
        imeAction = ImeAction.Done
      ),
      keyboardActions = KeyboardActions(onDone = { submit() }),
      modifier = Modifier
        .fillMaxWidth()
        .testTag("auth_phone_input")
    )
    Button(
      onClick = submit,
      enabled = !isBusy,
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .testTag("auth_send_code_button")
    ) {
      if (isBusy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
      else Text("Continue with Phone")
    }
    OutlinedButton(
      onClick = onRequestQr,
      enabled = !isBusy,
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .testTag("auth_switch_qr_button")
    ) {
      Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
      Spacer(Modifier.width(6.dp))
      Text("Sign In with QR Code")
    }
  }

  if (showCountryPicker) {
    CountryCodePickerSheet(
      onSelect = {
        selectedCountry = it
        showCountryPicker = false
      },
      onDismiss = { showCountryPicker = false }
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CountryCodePickerSheet(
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

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(
      usePlatformDefaultWidth = false,
      decorFitsSystemWindows = false
    )
  ) {
    Surface(
      modifier = Modifier.fillMaxSize(),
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
            title = { Text("Select Country", style = MaterialTheme.typography.titleLarge) },
            navigationIcon = {
              IconButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("country_picker_close_button")
              ) {
                Icon(Icons.Filled.Close, contentDescription = "Close country picker")
              }
            },
            colors = TopAppBarDefaults.topAppBarColors(
              containerColor = MaterialTheme.colorScheme.surface
            )
          )
        }
      ) { innerPadding ->
        Column(
          modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .padding(horizontal = 16.dp, vertical = 12.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Search country or dial code") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
              if (query.isNotEmpty()) {
                IconButton(onClick = { query = "" }) {
                  Icon(Icons.Filled.Close, contentDescription = "Clear country search")
                }
              }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier
              .fillMaxWidth()
              .testTag("country_picker_search_input")
          )
          LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(2.dp)
          ) {
            items(matches, key = { it.iso }) { option ->
              Surface(
                onClick = { onSelect(option) },
                modifier = Modifier
                  .fillMaxWidth()
                  .heightIn(min = 48.dp)
                  .testTag("country_option_${option.iso.lowercase()}")
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Text(option.name, style = MaterialTheme.typography.bodyLarge)
                  Text(
                    option.dialCode,
                    style = MonoDataStyle,
                    color = MaterialTheme.colorScheme.primary
                  )
                }
              }
              HorizontalDivider(color = ConduitThemeExtras.colors.cardBorder)
            }
          }
        }
      }
    }
  }
}

@Composable
private fun CodeEntryContent(
  step: TelegramAuthStep.WaitCode,
  isBusy: Boolean,
  onSubmitCode: (String) -> Unit,
  onResendCode: () -> Unit
) {
  val focusManager = LocalFocusManager.current
  var code by remember { mutableStateOf("") }
  var codeError by remember { mutableStateOf<String?>(null) }
  var resendLeft by remember(step.resendTimeoutSeconds, step.deliveryChannel) {
    mutableIntStateOf(step.resendTimeoutSeconds.coerceAtLeast(0))
  }

  LaunchedEffect(step.resendTimeoutSeconds, step.deliveryChannel) {
    while (resendLeft > 0) {
      delay(1000L)
      resendLeft--
    }
  }

  val submit = {
    if (!isBusy) {
      val err = AuthFormValidator.validateOtpCode(code, step.codeLength)
      if (err != null) {
        codeError = err
      } else {
        codeError = null
        focusManager.clearFocus()
        onSubmitCode(code.trim())
      }
    }
  }

  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    PhaseNoticeBanner(
      badge = step.deliveryChannel.label.uppercase(),
      message = "${step.deliveryChannel.instruction} (${step.maskedPhone})",
      tone = PillTone.PRIMARY
    )
    OutlinedTextField(
      value = code,
      onValueChange = { input ->
        code = input.filter { it.isDigit() }.take(8)
        codeError = null
      },
      label = { Text("Verification code (${step.codeLength} digits)") },
      isError = codeError != null,
      supportingText = {
        Text(codeError ?: "Digits stay visible so you can verify or paste your code.")
      },
      singleLine = true,
      keyboardOptions = KeyboardOptions(
        keyboardType = KeyboardType.Number,
        imeAction = ImeAction.Done
      ),
      keyboardActions = KeyboardActions(onDone = { submit() }),
      modifier = Modifier
        .fillMaxWidth()
        .testTag("auth_code_input")
    )
    Button(
      onClick = submit,
      enabled = !isBusy,
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .testTag("auth_verify_code_button")
    ) {
      if (isBusy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
      else Text("Verify Code")
    }
    if (step.nextDeliveryChannel != null || resendLeft > 0) {
      OutlinedButton(
        onClick = onResendCode,
        enabled = !isBusy && resendLeft == 0,
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 48.dp)
          .testTag("auth_resend_code_button")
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
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    Text(
      "On another logged-in Telegram device, open Settings → Devices → Link Desktop Device and scan this code.",
      style = MaterialTheme.typography.bodyMedium,
      color = ConduitThemeExtras.colors.mutedText,
      textAlign = TextAlign.Center
    )

    // Always render QR on pure white quiet zone for reliable scanning in dark and light themes
    Box(
      modifier = Modifier
        .size(220.dp)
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
        modifier = Modifier
          .weight(1f)
          .heightIn(min = 48.dp)
          .testTag("auth_qr_refresh_button")
      ) {
        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text("Refresh")
      }
      OutlinedButton(
        onClick = onCopyLink,
        modifier = Modifier
          .weight(1f)
          .heightIn(min = 48.dp)
          .testTag("auth_qr_copy_button")
      ) {
        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text("Copy")
      }
    }
    OutlinedButton(
      onClick = onCancel,
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .testTag("auth_qr_cancel_button")
    ) {
      Text("Use Phone Number Instead")
    }
  }
}

@Composable
private fun PasswordEntryContent(
  step: TelegramAuthStep.WaitPassword,
  isBusy: Boolean,
  onSubmitPassword: (String) -> Unit
) {
  val focusManager = LocalFocusManager.current
  var password by remember { mutableStateOf("") }
  var passwordVisible by remember { mutableStateOf(false) }
  var passwordError by remember { mutableStateOf<String?>(null) }

  val submit = {
    if (!isBusy) {
      val err = AuthFormValidator.validatePassword(password)
      if (err != null) {
        passwordError = err
      } else {
        passwordError = null
        focusManager.clearFocus()
        onSubmitPassword(password)
      }
    }
  }

  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(
      "Two-step verification is enabled on this Telegram account.",
      style = MaterialTheme.typography.bodyMedium,
      color = ConduitThemeExtras.colors.mutedText
    )
    if (step.passwordHint.isNotBlank()) {
      StatusPill(text = "HINT: ${step.passwordHint}", tone = PillTone.NEUTRAL)
    }
    OutlinedTextField(
      value = password,
      onValueChange = {
        password = it
        passwordError = null
      },
      label = { Text("2FA Cloud Password") },
      leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
      trailingIcon = {
        IconButton(
          onClick = { passwordVisible = !passwordVisible },
          modifier = Modifier.testTag("auth_password_visibility_toggle")
        ) {
          Icon(
            imageVector = if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
            contentDescription = if (passwordVisible) "Hide password" else "Show password"
          )
        }
      },
      isError = passwordError != null,
      supportingText = {
        Text(passwordError ?: "Your cloud password is sent directly to Telegram via TDLib.")
      },
      singleLine = true,
      visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
      keyboardOptions = KeyboardOptions(
        keyboardType = KeyboardType.Password,
        imeAction = ImeAction.Done
      ),
      keyboardActions = KeyboardActions(onDone = { submit() }),
      modifier = Modifier
        .fillMaxWidth()
        .testTag("auth_password_input")
    )
    Button(
      onClick = submit,
      enabled = !isBusy,
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .testTag("auth_verify_password_button")
    ) {
      if (isBusy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
      else Text("Unlock Account")
    }
  }
}

@Composable
private fun EmailAddressEntryContent(
  isBusy: Boolean,
  onSubmitEmail: (String) -> Unit
) {
  val focusManager = LocalFocusManager.current
  var email by remember { mutableStateOf("") }
  var emailError by remember { mutableStateOf<String?>(null) }

  val submit = {
    if (!isBusy) {
      val err = AuthFormValidator.validateEmail(email)
      if (err != null) {
        emailError = err
      } else {
        emailError = null
        focusManager.clearFocus()
        onSubmitEmail(email.trim())
      }
    }
  }

  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    PhaseNoticeBanner(
      badge = "EMAIL REQUIRED",
      message = "Telegram requires linking or confirming an accessible email address to receive your login code.",
      tone = PillTone.PRIMARY
    )
    OutlinedTextField(
      value = email,
      onValueChange = {
        email = it
        emailError = null
      },
      label = { Text("Email address") },
      placeholder = { Text("name@example.com") },
      leadingIcon = { Icon(Icons.Filled.Email, contentDescription = null) },
      isError = emailError != null,
      supportingText = {
        Text(emailError ?: "Leading or trailing spaces are trimmed when you submit.")
      },
      singleLine = true,
      keyboardOptions = KeyboardOptions(
        keyboardType = KeyboardType.Email,
        imeAction = ImeAction.Done
      ),
      keyboardActions = KeyboardActions(onDone = { submit() }),
      modifier = Modifier
        .fillMaxWidth()
        .testTag("auth_email_input")
    )
    Button(
      onClick = submit,
      enabled = !isBusy,
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .testTag("auth_submit_email_button")
    ) {
      if (isBusy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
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
  val focusManager = LocalFocusManager.current
  var code by remember(step.emailPattern) { mutableStateOf("") }
  var codeError by remember(step.emailPattern) { mutableStateOf<String?>(null) }
  var resetLeft by remember(step.canResetEmail, step.resetAvailableInSeconds) {
    mutableIntStateOf(if (step.canResetEmail) 0 else step.resetAvailableInSeconds.coerceAtLeast(0))
  }

  LaunchedEffect(step.canResetEmail, step.resetAvailableInSeconds) {
    while (resetLeft > 0) {
      delay(1000L)
      resetLeft--
    }
  }

  val submit = {
    if (!isBusy) {
      val err = AuthFormValidator.validateEmailCode(code, step.codeLength)
      if (err != null) {
        codeError = err
      } else {
        codeError = null
        focusManager.clearFocus()
        onSubmitCode(code.trim())
      }
    }
  }

  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
        codeError = null
      },
      label = { Text("Email verification code (${step.codeLength} digits)") },
      leadingIcon = { Icon(Icons.Filled.Email, contentDescription = null) },
      isError = codeError != null,
      supportingText = {
        Text(codeError ?: "Digits stay visible so you can check or paste the code.")
      },
      singleLine = true,
      keyboardOptions = KeyboardOptions(
        keyboardType = KeyboardType.Number,
        imeAction = ImeAction.Done
      ),
      keyboardActions = KeyboardActions(onDone = { submit() }),
      modifier = Modifier
        .fillMaxWidth()
        .testTag("auth_email_code_input")
    )
    Button(
      onClick = submit,
      enabled = !isBusy,
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .testTag("auth_verify_email_code_button")
    ) {
      if (isBusy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
      else Text("Verify Email Code")
    }
    OutlinedButton(
      onClick = onResendCode,
      enabled = !isBusy,
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .testTag("auth_resend_email_code_button")
    ) {
      Text("Resend Email Code")
    }
    OutlinedButton(
      onClick = onResetEmail,
      enabled = !isBusy && (step.canResetEmail || resetLeft == 0),
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .testTag("auth_reset_email_button")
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
