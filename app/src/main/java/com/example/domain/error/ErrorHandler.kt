package com.example.domain.error

import com.example.domain.model.LogSeverity
import com.example.domain.model.LogTag
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Typed error hierarchy separating internal causes from safe user-facing messages.
 */
sealed class AppError(
  open val userMessage: String,
  open val logTag: LogTag,
  val causeException: Throwable? = null
) {
  class Validation(message: String) : AppError(message, LogTag.UI)
  class Network(message: String, cause: Throwable? = null) : AppError(message, LogTag.PROXY, cause)
  class Security(message: String, cause: Throwable? = null) : AppError(message, LogTag.SECURITY, cause)
  class Storage(message: String, cause: Throwable? = null) : AppError(message, LogTag.STORAGE, cause)
  class Database(message: String, cause: Throwable? = null) : AppError(message, LogTag.ENGINE, cause)
  class EnginePending(message: String) : AppError(message, LogTag.ENGINE)
  class Unknown(message: String, cause: Throwable? = null) : AppError(message, LogTag.ENGINE, cause)
}

/**
 * Centralized error mapper and reporter preventing raw stack traces or secrets from leaking to UI.
 */
class ErrorHandler(
  private val logSink: (severity: LogSeverity, tag: LogTag, message: String) -> Unit
) {
  fun map(throwable: Throwable, defaultTag: LogTag = LogTag.ENGINE): AppError {
    return when (throwable) {
      is IllegalArgumentException -> AppError.Validation(throwable.message ?: "Invalid input.")
      is IllegalStateException -> AppError.EnginePending(throwable.message ?: "Operation unavailable in current phase.")
      is SocketTimeoutException -> AppError.Network("Connection timed out.", throwable)
      is UnknownHostException -> AppError.Network("Host could not be resolved.", throwable)
      is IOException -> AppError.Storage(throwable.message ?: "I/O operation failed.", throwable)
      else -> when (defaultTag) {
        LogTag.SECURITY -> AppError.Security("Security operation failed (${throwable.javaClass.simpleName}).", throwable)
        LogTag.STORAGE -> AppError.Storage("Storage operation failed (${throwable.javaClass.simpleName}).", throwable)
        LogTag.PROXY -> AppError.Network("Network operation failed (${throwable.javaClass.simpleName}).", throwable)
        else -> AppError.Unknown("Unexpected error (${throwable.javaClass.simpleName}).", throwable)
      }
    }
  }

  fun report(throwable: Throwable, contextLabel: String, defaultTag: LogTag = LogTag.ENGINE): AppError {
    val mapped = map(throwable, defaultTag)
    val severity = if (mapped is AppError.Validation || mapped is AppError.EnginePending) {
      LogSeverity.WARN
    } else {
      LogSeverity.ERROR
    }
    logSink(severity, mapped.logTag, "$contextLabel: ${mapped.userMessage}")
    return mapped
  }
}
