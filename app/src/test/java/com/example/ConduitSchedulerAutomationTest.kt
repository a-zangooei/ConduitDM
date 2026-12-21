package com.example

import android.content.Context
import android.content.pm.PackageManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ConduitDatabase
import com.example.data.repository.AutomationRuleRepository
import com.example.data.repository.DownloadHistoryRepository
import com.example.data.repository.DownloadRepository
import com.example.data.repository.ScheduleRepository
import com.example.data.repository.SchedulerHistoryRepository
import com.example.data.repository.SettingsRepository
import com.example.data.repository.StatsRepository
import com.example.domain.model.AppSettings
import com.example.domain.model.AutomationActionType
import com.example.domain.model.AutomationRuleModel
import com.example.domain.model.AutomationTriggerType
import com.example.domain.model.BatterySnapshot
import com.example.domain.model.DailyStatModel
import com.example.domain.model.DownloadHoldReason
import com.example.domain.model.DownloadPriority
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.model.NetworkSnapshot
import com.example.domain.model.ResolvedTelegramFile
import com.example.domain.model.ScheduleNetworkMode
import com.example.domain.model.ScheduleRuleModel
import com.example.domain.model.ScheduleType
import com.example.domain.model.SchedulerEventOutcome
import com.example.domain.model.SchedulerEventSource
import com.example.domain.model.SchedulerEventType
import com.example.domain.util.ScheduleCalculator
import com.example.engine.download.ConduitDownloadEngine
import com.example.engine.download.TelegramFileGateway
import com.example.engine.scheduler.DownloadAutomationCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConduitSchedulerAutomationTest {

  private lateinit var context: Context
  private lateinit var db: ConduitDatabase
  private lateinit var tempDir: File
  private lateinit var scheduleRepo: ScheduleRepository
  private lateinit var automationRepo: AutomationRuleRepository
  private lateinit var historyRepo: SchedulerHistoryRepository
  private lateinit var statsRepo: StatsRepository
  private lateinit var settingsRepo: SettingsRepository
  private lateinit var downloadRepo: DownloadRepository
  private lateinit var downloadHistoryRepo: DownloadHistoryRepository
  private lateinit var engine: ConduitDownloadEngine

  private val fakeClock = AtomicLong(0L)
  @Volatile private var fakeTz: TimeZone = TimeZone.getTimeZone("UTC")
  @Volatile private var fakeNet = NetworkSnapshot(isConnected = true, transportLabel = "Wi-Fi", isMetered = false, isWifi = true)
  @Volatile private var fakeBat = BatterySnapshot(isCharging = true, levelPercent = 85, isPowerSaveMode = false)
  @Volatile private var fakeFreeBytes = 2L * 1024L * 1024L * 1024L

  private class FakeGateway : TelegramFileGateway {
    private val data = ByteArray(1024) { (it % 127).toByte() }
    override suspend fun resolveMessageLink(accountId: Long, link: String): Result<ResolvedTelegramFile> =
      Result.failure(UnsupportedOperationException())
    override suspend fun listSavedMedia(accountId: Long, fromMessageId: Long, limit: Int): Result<List<com.example.domain.model.SavedMediaItem>> =
      Result.success(emptyList())
    override suspend fun resolveRemoteFile(accountId: Long, remoteFileId: String): Result<Int> =
      Result.success(77)
    override suspend fun downloadRange(accountId: Long, fileId: Int, priority: Int, offset: Long, limit: Long): Result<Unit> =
      Result.success(Unit)
    override suspend fun readRangePart(accountId: Long, fileId: Int, offset: Long, count: Int): Result<ByteArray> {
      val safeCount = count.coerceAtMost((data.size - offset.toInt()).coerceAtLeast(0))
      return Result.success(data.copyOfRange(offset.toInt(), offset.toInt() + safeCount))
    }
    override suspend fun cancelFileDownload(accountId: Long, fileId: Int): Result<Unit> = Result.success(Unit)
    override suspend fun deleteCachedFile(accountId: Long, fileId: Int): Result<Unit> = Result.success(Unit)
  }

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db = Room.inMemoryDatabaseBuilder(context, ConduitDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    tempDir = File(context.cacheDir, "sched_test_${System.nanoTime()}").apply { mkdirs() }
    scheduleRepo = ScheduleRepository(db.scheduleDao())
    automationRepo = AutomationRuleRepository(db.automationRuleDao())
    historyRepo = SchedulerHistoryRepository(db.schedulerHistoryDao())
    statsRepo = StatsRepository(db.statsDao())
    settingsRepo = SettingsRepository(db.settingsDao())
    downloadRepo = DownloadRepository(db.downloadDao())
    downloadHistoryRepo = DownloadHistoryRepository(db.downloadHistoryDao())

    fakeTz = TimeZone.getTimeZone("UTC")
    // Fixed Wednesday 2026-06-10 02:30 UTC
    fakeClock.set(utcMillis(2026, 6, 10, 2, 30))
    fakeNet = NetworkSnapshot(isConnected = true, transportLabel = "Wi-Fi", isMetered = false, isWifi = true)
    fakeBat = BatterySnapshot(isCharging = true, levelPercent = 85, isPowerSaveMode = false)
    fakeFreeBytes = 2L * 1024L * 1024L * 1024L

    engine = ConduitDownloadEngine(
      downloadRootProvider = { tempDir },
      availableBytesProvider = { fakeFreeBytes },
      gateway = FakeGateway(),
      downloadRepository = downloadRepo,
      historyRepository = downloadHistoryRepo,
      statsRepository = statsRepo,
      settingsRepository = settingsRepo,
      ioDispatcher = Dispatchers.IO,
      nowMillisProvider = { fakeClock.get() }
    )
  }

  @After
  fun tearDown() = runTest {
    engine.shutdown()
    db.close()
    tempDir.deleteRecursively()
  }

  private fun newCoordinator() = DownloadAutomationCoordinator(
    scheduleRepository = scheduleRepo,
    automationRuleRepository = automationRepo,
    historyRepository = historyRepo,
    statsRepository = statsRepo,
    settingsRepository = settingsRepo,
    downloadEngine = engine,
    networkProvider = { fakeNet },
    batteryProvider = { fakeBat },
    availableStorageBytesProvider = { fakeFreeBytes },
    clockMillis = { fakeClock.get() },
    timezoneProvider = { fakeTz }
  )

  private fun utcMillis(year: Int, month1Based: Int, day: Int, hour: Int, minute: Int): Long =
    Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
      set(year, month1Based - 1, day, hour, minute, 0)
      set(Calendar.MILLISECOND, 0)
    }.timeInMillis

  @Test
  fun scheduleCalculator_supportsAllFourTypesAndOvernightAndTimezone() {
    val utc = TimeZone.getTimeZone("UTC")
    val wed0230 = utcMillis(2026, 6, 10, 2, 30)

    // ONE_TIME future vs expired
    val futureOnce = ScheduleRuleModel(
      id = 1, label = "Once", scheduleType = ScheduleType.ONE_TIME,
      oneTimeTriggerMillis = wed0230 + 3_600_000L, timezoneId = "UTC"
    )
    assertEquals(wed0230 + 3_600_000L, ScheduleCalculator.computeNextRunAtMillis(futureOnce, wed0230, utc))
    val pastOnce = futureOnce.copy(oneTimeTriggerMillis = wed0230 - 60_000L)
    assertNull(ScheduleCalculator.computeNextRunAtMillis(pastOnce, wed0230, utc))

    // DAILY overnight window 23:00 -> 05:00
    val dailyOvernight = ScheduleRuleModel(
      id = 2, label = "Night", scheduleType = ScheduleType.DAILY,
      startMinuteOfDay = 23 * 60, endMinuteOfDay = 5 * 60, timezoneId = "UTC"
    )
    assertTrue(ScheduleCalculator.isWindowActive(dailyOvernight, wed0230, utc))
    assertFalse(ScheduleCalculator.isWindowActive(dailyOvernight, utcMillis(2026, 6, 10, 12, 0), utc))

    // WEEKLY (Monday only = bit 0)
    val monOnly = ScheduleRuleModel(
      id = 3, label = "Mon", scheduleType = ScheduleType.WEEKLY,
      startMinuteOfDay = 8 * 60, endMinuteOfDay = 12 * 60, daysOfWeekMask = 1, timezoneId = "UTC"
    )
    val nextMon = ScheduleCalculator.computeNextRunAtMillis(monOnly, wed0230, utc)
    assertNotNull(nextMon)
    val cal = Calendar.getInstance(utc).apply { timeInMillis = nextMon!! }
    assertEquals(Calendar.MONDAY, cal.get(Calendar.DAY_OF_WEEK))
    assertEquals(8, cal.get(Calendar.HOUR_OF_DAY))

    // REPEATING (every 30 min)
    val repeating = ScheduleRuleModel(
      id = 4, label = "Repeat", scheduleType = ScheduleType.REPEATING,
      oneTimeTriggerMillis = utcMillis(2026, 6, 10, 2, 0),
      startMinuteOfDay = 0, endMinuteOfDay = 15,
      repeatIntervalMinutes = 30, timezoneId = "UTC"
    )
    assertEquals(utcMillis(2026, 6, 10, 3, 0), ScheduleCalculator.computeNextRunAtMillis(repeating, wed0230, utc))

    // Timezone shift moves window wall-clock evaluation
    val tokyo = TimeZone.getTimeZone("Asia/Tokyo") // UTC+9 -> 02:30 UTC is 11:30 JST
    val morningWindow = ScheduleRuleModel(
      id = 5, label = "Morning", scheduleType = ScheduleType.DAILY,
      startMinuteOfDay = 10 * 60, endMinuteOfDay = 13 * 60
    )
    assertFalse(ScheduleCalculator.isWindowActive(morningWindow, wed0230, utc))
    assertTrue(ScheduleCalculator.isWindowActive(morningWindow, wed0230, tokyo))
  }

  @Test
  fun deviceReboot_skipsMissedSchedulesAndLogsRebootReconciliation() = runTest {
    val pastTrigger = utcMillis(2026, 6, 10, 0, 10)
    scheduleRepo.saveRule(
      ScheduleRuleModel(
        label = "Missed Window",
        isEnabled = true,
        scheduleType = ScheduleType.DAILY,
        startMinuteOfDay = 10,
        endMinuteOfDay = 60,
        timezoneId = "UTC",
        nextRunAtMillis = pastTrigger,
        lastTriggeredAtMillis = null
      )
    )
    val coordinator = newCoordinator()
    coordinator.onDeviceReboot()

    val events = historyRepo.observeRecent(20).first()
    assertTrue(events.any { it.eventType == SchedulerEventType.SKIPPED_MISSED && it.outcome == SchedulerEventOutcome.SKIPPED })
    assertTrue(events.any { it.eventType == SchedulerEventType.RESCHEDULED_REBOOT && it.outcome == SchedulerEventOutcome.SUCCESS })

    val updated = scheduleRepo.getAll().first()
    assertNotNull(updated.nextRunAtMillis)
    assertTrue(updated.nextRunAtMillis!! > fakeClock.get())
    coordinator.close()
  }

  @Test
  fun duplicateExecutionPrevention_runsScheduleOnlyOncePerWindow() = runTest {
    scheduleRepo.saveRule(
      ScheduleRuleModel(
        label = "Night Active",
        isEnabled = true,
        scheduleType = ScheduleType.DAILY,
        startMinuteOfDay = 60,
        endMinuteOfDay = 360,
        networkMode = ScheduleNetworkMode.WIFI_ONLY,
        timezoneId = "UTC"
      )
    )
    val coordinator = newCoordinator()
    coordinator.evaluateNow("first")
    coordinator.evaluateNow("second")
    coordinator.evaluateNow("third")

    val executed = historyRepo.observeRecent(50).first().filter {
      it.sourceType == SchedulerEventSource.SCHEDULE && it.eventType == SchedulerEventType.EXECUTED
    }
    assertEquals(1, executed.size)
    coordinator.close()
  }

  @Test
  fun batterySaver_holdsActiveAndQueuedButPreservesUserPaused_andResumesWhenCleared() = runTest {
    settingsRepo.update(AppSettings(pauseOnBatterySaver = true, resumeOnConnectivityRestored = true))
    val userPausedId = downloadRepo.saveTask(
      DownloadTaskModel(
        accountId = 1, fileName = "user_paused.bin", remoteFileId = "rem-1", telegramFileId = 10,
        totalBytes = 1024, status = DownloadStatus.PAUSED, failureReason = "Paused by user"
      )
    )
    val queuedId = downloadRepo.saveTask(
      DownloadTaskModel(
        accountId = 1, fileName = "queued.bin", remoteFileId = "rem-2", telegramFileId = 11,
        totalBytes = 1024, status = DownloadStatus.QUEUED
      )
    )

    val coordinator = newCoordinator()
    // Turn Battery Saver ON
    fakeBat = fakeBat.copy(isPowerSaveMode = true)
    coordinator.evaluateNow("battery_saver_on")

    val heldTask = downloadRepo.getById(queuedId)!!
    assertEquals(DownloadStatus.PAUSED, heldTask.status)
    assertTrue(heldTask.failureReason?.startsWith(DownloadAutomationCoordinator.BATTERY_SAVER_HOLD_PREFIX) == true)

    val userPausedAfter = downloadRepo.getById(userPausedId)!!
    assertEquals(DownloadStatus.PAUSED, userPausedAfter.status)
    assertEquals("Paused by user", userPausedAfter.failureReason)

    // Turn Battery Saver OFF
    fakeBat = fakeBat.copy(isPowerSaveMode = false)
    coordinator.evaluateNow("battery_saver_off")

    val afterResume = downloadRepo.getById(queuedId)!!
    assertTrue(afterResume.status != DownloadStatus.PAUSED || afterResume.failureReason == null)
    // User-paused task MUST remain paused
    assertEquals(DownloadStatus.PAUSED, downloadRepo.getById(userPausedId)!!.status)
    assertEquals("Paused by user", downloadRepo.getById(userPausedId)!!.failureReason)
    coordinator.close()
  }

  @Test
  fun dailyTransferLimit_pausesUntilMidnightReset_thenResumes() = runTest {
    settingsRepo.update(AppSettings(maxDailyTransferMb = 100, pauseOnBatterySaver = false))
    statsRepo.upsert(DailyStatModel(dateIso = "2026-06-10", bytesDownloaded = 120L * 1024L * 1024L))
    val taskId = downloadRepo.saveTask(
      DownloadTaskModel(
        accountId = 1, fileName = "cap.bin", remoteFileId = "rem-cap", telegramFileId = 20,
        totalBytes = 1024, status = DownloadStatus.QUEUED
      )
    )

    val coordinator = newCoordinator()
    val stateLimited = coordinator.evaluateNow("hit_cap")
    assertTrue(stateLimited.isDailyLimitPaused)
    assertEquals(DownloadStatus.PAUSED, downloadRepo.getById(taskId)!!.status)
    assertTrue(downloadRepo.getById(taskId)!!.failureReason!!.startsWith(DownloadAutomationCoordinator.DAILY_LIMIT_HOLD_PREFIX))

    // Advance past local midnight to 2026-06-11 00:05 UTC
    fakeClock.set(utcMillis(2026, 6, 11, 0, 5))
    val stateReset = coordinator.evaluateNow("midnight_check")
    assertFalse(stateReset.isDailyLimitPaused)

    val events = historyRepo.observeRecent(20).first()
    assertTrue(events.any { it.eventType == SchedulerEventType.RESUMED_MIDNIGHT_RESET })
    coordinator.close()
  }

  @Test
  fun outsideScheduleWindow_followsEachSchedulesAutoPauseToggle() = runTest {
    settingsRepo.update(AppSettings(enforceRestrictedHoursPause = true, pauseOnBatterySaver = false))
    // Schedule window 10:00-12:00 UTC (we are at 02:30 UTC) with autoPauseOutsideWindow = FALSE
    val schedId = scheduleRepo.saveRule(
      ScheduleRuleModel(
        label = "Soft Window",
        isEnabled = true,
        scheduleType = ScheduleType.DAILY,
        startMinuteOfDay = 10 * 60,
        endMinuteOfDay = 12 * 60,
        autoPauseOutsideWindow = false,
        timezoneId = "UTC"
      )
    )
    val taskId = downloadRepo.saveTask(
      DownloadTaskModel(
        accountId = 1, fileName = "soft.bin", remoteFileId = "rem-soft", telegramFileId = 30,
        totalBytes = 1024, status = DownloadStatus.QUEUED
      )
    )
    val coordinator = newCoordinator()
    val softState = coordinator.evaluateNow("soft")
    assertFalse(softState.isWindowRestrictedPaused)
    assertEquals(DownloadStatus.QUEUED, downloadRepo.getById(taskId)!!.status)

    // Enable autoPauseOutsideWindow = TRUE -> should hold
    scheduleRepo.saveRule(scheduleRepo.getById(schedId)!!.copy(autoPauseOutsideWindow = true))
    val strictState = coordinator.evaluateNow("strict")
    assertTrue(strictState.isWindowRestrictedPaused)
    assertEquals(DownloadStatus.PAUSED, downloadRepo.getById(taskId)!!.status)
    assertTrue(downloadRepo.getById(taskId)!!.failureReason!!.startsWith(DownloadAutomationCoordinator.SCHEDULE_HOLD_PREFIX))
    coordinator.close()
  }

  @Test
  fun automationRule_triggersRealDownloadEngineWhenConditionsMatchAndSkipsWhenNot() = runTest {
    val ruleId = automationRepo.saveRule(
      AutomationRuleModel(
        label = "Start on Wi-Fi + Storage",
        isEnabled = true,
        triggerType = AutomationTriggerType.MANUAL,
        networkMode = ScheduleNetworkMode.WIFI_ONLY,
        requireCharging = false,
        pauseInBatterySaver = true,
        minStorageMb = 512,
        actionType = AutomationActionType.START_QUEUE
      )
    )
    val coordinator = newCoordinator()

    // Cellular -> should skip
    fakeNet = NetworkSnapshot(isConnected = true, transportLabel = "Cellular", isMetered = true, isWifi = false)
    val skippedEvent = coordinator.runAutomationRuleNow(ruleId)
    assertEquals(SchedulerEventOutcome.SKIPPED, skippedEvent.outcome)
    assertEquals(SchedulerEventType.SKIPPED_CONDITION, skippedEvent.eventType)

    // Wi-Fi + enough storage -> executes real queue start
    fakeNet = NetworkSnapshot(isConnected = true, transportLabel = "Wi-Fi", isMetered = false, isWifi = true)
    engine.pauseQueue()
    assertTrue(engine.isQueuePaused.value)

    val okEvent = coordinator.runAutomationRuleNow(ruleId)
    assertEquals(SchedulerEventOutcome.SUCCESS, okEvent.outcome)
    assertEquals(SchedulerEventType.EXECUTED, okEvent.eventType)
    assertFalse(engine.isQueuePaused.value)
    coordinator.close()
  }

  @Test
  fun manifest_declaresBootCompletedAndNoExactAlarmPermissions() {
    val info = context.packageManager.getPackageInfo(
      context.packageName,
      PackageManager.GET_PERMISSIONS or PackageManager.GET_RECEIVERS
    )
    val perms = info.requestedPermissions?.toSet().orEmpty()
    assertTrue("RECEIVE_BOOT_COMPLETED required", "android.permission.RECEIVE_BOOT_COMPLETED" in perms)
    assertFalse("SCHEDULE_EXACT_ALARM must not be requested", "android.permission.SCHEDULE_EXACT_ALARM" in perms)
    assertFalse("USE_EXACT_ALARM must not be requested", "android.permission.USE_EXACT_ALARM" in perms)

    val receiver = info.receivers?.firstOrNull { it.name.endsWith("ScheduleSystemBroadcastReceiver") }
    assertNotNull("ScheduleSystemBroadcastReceiver must be registered", receiver)
    assertFalse("ScheduleSystemBroadcastReceiver must not be exported", receiver!!.exported)
  }

  @Test
  fun multiReasonPolicyHolds_surviveRestartPartialReleaseAndMidnightReset() = runTest {
    // Task A is eligible for policy holds; Task B is manually paused by the user.
    settingsRepo.update(
      AppSettings(
        pauseOnBatterySaver = true,
        enforceRestrictedHoursPause = true,
        maxDailyTransferMb = 100
      )
    )
    // Strict schedule window 10:00–12:00 UTC while clock is 02:30 UTC -> outside window!
    scheduleRepo.saveRule(
      ScheduleRuleModel(
        label = "Morning Window",
        isEnabled = true,
        scheduleType = ScheduleType.DAILY,
        startMinuteOfDay = 10 * 60,
        endMinuteOfDay = 12 * 60,
        autoPauseOutsideWindow = true,
        timezoneId = "UTC"
      )
    )
    val taskA = downloadRepo.saveTask(
      DownloadTaskModel(
        accountId = 1, fileName = "policy_held.bin", remoteFileId = "rem-ph", telegramFileId = 40,
        totalBytes = 1024, status = DownloadStatus.QUEUED
      )
    )
    val taskB = downloadRepo.saveTask(
      DownloadTaskModel(
        accountId = 1, fileName = "manual_pause.bin", remoteFileId = "rem-mp", telegramFileId = 41,
        totalBytes = 1024, status = DownloadStatus.PAUSED, failureReason = "Paused by user"
      )
    )

    // Turn BOTH Battery Saver ON and exceed Daily Transfer Limit while outside schedule window
    fakeBat = fakeBat.copy(isPowerSaveMode = true)
    statsRepo.upsert(DailyStatModel(dateIso = "2026-06-10", bytesDownloaded = 120L * 1024L * 1024L))

    val coordinator1 = newCoordinator()
    coordinator1.evaluateNow("triple_hold")

    val heldA = downloadRepo.getById(taskA)!!
    assertEquals(DownloadStatus.PAUSED, heldA.status)
    assertTrue(
      "Expected multi-reason policy hold on Task A, got ${heldA.policyHoldReasons}",
      heldA.policyHoldReasons.containsAll(
        setOf(DownloadHoldReason.BATTERY_SAVER, DownloadHoldReason.DAILY_LIMIT, DownloadHoldReason.SCHEDULE_WINDOW)
      )
    )
    val persistedSettings = settingsRepo.settings.first()
    assertTrue(
      persistedSettings.activePolicyHoldReasons.containsAll(
        setOf(DownloadHoldReason.BATTERY_SAVER, DownloadHoldReason.DAILY_LIMIT, DownloadHoldReason.SCHEDULE_WINDOW)
      )
    )
    assertEquals("2026-06-10", persistedSettings.lastDailyLimitHoldDateIso)
    coordinator1.close()

    // Simulate process restart with a fresh engine + fresh coordinator sharing Room
    engine.shutdown()
    engine = ConduitDownloadEngine(
      downloadRootProvider = { tempDir },
      availableBytesProvider = { fakeFreeBytes },
      gateway = FakeGateway(),
      downloadRepository = downloadRepo,
      historyRepository = downloadHistoryRepo,
      statsRepository = statsRepo,
      settingsRepository = settingsRepo,
      ioDispatcher = Dispatchers.IO,
      nowMillisProvider = { fakeClock.get() }
    )
    val coordinator2 = newCoordinator()

    // Release ONLY Battery Saver after restart (Daily Limit & Schedule Window are still active!)
    fakeBat = fakeBat.copy(isPowerSaveMode = false)
    engine.reconcileAfterRestart()
    coordinator2.evaluateNow("restart_battery_off")

    val partiallyReleased = downloadRepo.getById(taskA)!!
    assertEquals(DownloadStatus.PAUSED, partiallyReleased.status)
    assertFalse(DownloadHoldReason.BATTERY_SAVER in partiallyReleased.policyHoldReasons)
    assertTrue(DownloadHoldReason.DAILY_LIMIT in partiallyReleased.policyHoldReasons)
    assertTrue(DownloadHoldReason.SCHEDULE_WINDOW in partiallyReleased.policyHoldReasons)

    // Simulate restart AFTER midnight on 2026-06-11 10:30 UTC (new day AND inside schedule window)
    fakeClock.set(utcMillis(2026, 6, 11, 10, 30))
    val coordinator3 = newCoordinator()
    coordinator3.evaluateNow("restart_after_midnight_in_window")

    val afterFullClear = downloadRepo.getById(taskA)!!
    assertTrue(afterFullClear.policyHoldReasons.isEmpty())
    assertTrue(afterFullClear.status != DownloadStatus.PAUSED)

    val settingsCleared = settingsRepo.settings.first()
    assertFalse(DownloadHoldReason.DAILY_LIMIT in settingsCleared.activePolicyHoldReasons)
    assertNull(settingsCleared.lastDailyLimitHoldDateIso)

    // User-paused task MUST remain paused across every restart and release
    val manualTaskAfter = downloadRepo.getById(taskB)!!
    assertEquals(DownloadStatus.PAUSED, manualTaskAfter.status)
    assertEquals("Paused by user", manualTaskAfter.failureReason)
    assertTrue(manualTaskAfter.policyHoldReasons.isEmpty())

    coordinator2.close()
    coordinator3.close()
  }
}
