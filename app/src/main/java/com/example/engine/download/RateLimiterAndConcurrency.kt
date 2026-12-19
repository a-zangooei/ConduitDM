package com.example.engine.download

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Coroutine-friendly token bucket byte-rate limiter.
 * A limit of 0 bytes/sec disables throttling completely.
 */
class TokenBucketRateLimiter(initialBytesPerSecond: Long = 0L) {
  private val limitBps = AtomicLong(initialBytesPerSecond.coerceAtLeast(0L))
  private val mutex = Mutex()
  private var availableTokens: Double = 0.0
  private var lastRefillNanos: Long = System.nanoTime()

  fun updateLimitBytesPerSecond(bytesPerSecond: Long) {
    limitBps.set(bytesPerSecond.coerceAtLeast(0L))
  }

  fun currentLimitBytesPerSecond(): Long = limitBps.get()

  suspend fun acquire(bytes: Int) {
    if (bytes <= 0) return
    val rate = limitBps.get()
    if (rate <= 0L) return

    var remainingWaitMs: Long
    while (true) {
      remainingWaitMs = mutex.withLock {
        val activeRate = limitBps.get()
        if (activeRate <= 0L) return@withLock 0L

        val now = System.nanoTime()
        val elapsedSec = ((now - lastRefillNanos).coerceAtLeast(0L)) / 1_000_000_000.0
        lastRefillNanos = now

        val burstCapacity = activeRate.toDouble().coerceAtLeast(bytes.toDouble())
        availableTokens = (availableTokens + elapsedSec * activeRate).coerceAtMost(burstCapacity)

        if (availableTokens >= bytes) {
          availableTokens -= bytes
          0L
        } else {
          val deficit = bytes - availableTokens
          ((deficit / activeRate) * 1000.0).toLong().coerceAtLeast(5L)
        }
      }
      if (remainingWaitMs <= 0L) return
      delay(remainingWaitMs.coerceAtMost(250L))
    }
  }
}

/**
 * Adjusts effective per-file chunk concurrency dynamically based on server
 * throttle signals (FLOOD_WAIT / timeouts) vs sustained healthy completions.
 */
class DynamicConcurrencyController(
  private val maxCeiling: Int,
  private val minFloor: Int = 1
) {
  private val ceiling = AtomicInteger(maxCeiling.coerceAtLeast(minFloor))
  private val current = AtomicInteger(maxCeiling.coerceAtLeast(minFloor))
  private val consecutiveSuccesses = AtomicInteger(0)

  val effectiveLimit: Int get() = current.get()

  fun updateCeiling(newMax: Int) {
    val safeMax = newMax.coerceAtLeast(minFloor)
    ceiling.set(safeMax)
    current.set(safeMax)
  }

  fun onChunkSuccess() {
    val streak = consecutiveSuccesses.incrementAndGet()
    if (streak >= 4) {
      consecutiveSuccesses.set(0)
      current.updateAndGet { prev -> (prev + 1).coerceAtMost(ceiling.get()) }
    }
  }

  fun onTransientFailure() {
    consecutiveSuccesses.set(0)
    current.updateAndGet { prev -> (prev - 1).coerceAtLeast(minFloor) }
  }

  fun onRateLimited() {
    consecutiveSuccesses.set(0)
    current.updateAndGet { prev -> (prev / 2).coerceAtLeast(minFloor) }
  }
}
