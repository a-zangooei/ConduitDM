package com.example

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ConduitDatabase
import com.example.data.repository.DownloadRepository
import com.example.domain.model.ChunkState
import com.example.domain.model.DownloadCategory
import com.example.domain.model.DownloadChunkModel
import com.example.domain.model.DownloadPriority
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.util.AuthFormValidator
import com.example.domain.util.DownloadActionSafety
import com.example.domain.util.summarizeChunks
import com.example.ui.theme.AmberDarkOnPrimary
import com.example.ui.theme.AmberDarkPrimary
import com.example.ui.theme.AmberLightOnPrimary
import com.example.ui.theme.AmberLightPrimary
import com.example.ui.theme.DarkBackground
import com.example.ui.theme.DarkOnPrimary
import com.example.ui.theme.DarkOnSurface
import com.example.ui.theme.DarkOnSurfaceMuted
import com.example.ui.theme.DarkOutline
import com.example.ui.theme.DarkPrimary
import com.example.ui.theme.DarkSurface
import com.example.ui.theme.DarkSurfaceVariant
import com.example.ui.theme.EmeraldDarkOnPrimary
import com.example.ui.theme.EmeraldDarkPrimary
import com.example.ui.theme.EmeraldLightOnPrimary
import com.example.ui.theme.EmeraldLightPrimary
import com.example.ui.theme.IndigoDarkOnPrimary
import com.example.ui.theme.IndigoDarkPrimary
import com.example.ui.theme.IndigoLightOnPrimary
import com.example.ui.theme.IndigoLightPrimary
import com.example.ui.theme.LightBackground
import com.example.ui.theme.LightOnPrimary
import com.example.ui.theme.LightOnSurface
import com.example.ui.theme.LightOnSurfaceMuted
import com.example.ui.theme.LightOutline
import com.example.ui.theme.LightPrimary
import com.example.ui.theme.LightSurface
import com.example.ui.theme.LightSurfaceVariant
import com.example.ui.theme.StatusAmberContainerDark
import com.example.ui.theme.StatusAmberContainerLight
import com.example.ui.theme.StatusAmberDark
import com.example.ui.theme.StatusAmberLight
import com.example.ui.theme.StatusCrimsonContainerDark
import com.example.ui.theme.StatusCrimsonContainerLight
import com.example.ui.theme.StatusCrimsonDark
import com.example.ui.theme.StatusCrimsonLight
import com.example.ui.theme.StatusEmeraldContainerDark
import com.example.ui.theme.StatusEmeraldContainerLight
import com.example.ui.theme.StatusEmeraldDark
import com.example.ui.theme.StatusEmeraldLight
import com.example.ui.theme.StatusOnErrorContainerDark
import com.example.ui.theme.StatusOnErrorContainerLight
import com.example.ui.theme.StatusOnErrorDark
import com.example.ui.theme.StatusOnErrorLight
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Stage2InteractionSafetyTest {

  private lateinit var db: ConduitDatabase
  private lateinit var downloadRepository: DownloadRepository

  @Before
  fun setUp() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    db = Room.inMemoryDatabaseBuilder(context, ConduitDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    downloadRepository = DownloadRepository(db.downloadDao())
  }

  @After
  fun tearDown() {
    db.close()
  }

  private fun sampleTask(
    id: Long = 0L,
    fileName: String = "video.mp4",
    status: DownloadStatus = DownloadStatus.QUEUED,
    totalBytes: Long = 10_000L,
    downloadedBytes: Long = 0L,
    startedAtMillis: Long? = null,
    queueOrder: Int = 1,
    sha256: String? = null
  ) = DownloadTaskModel(
    id = id,
    accountId = null,
    fileName = fileName,
    mimeType = "video/mp4",
    sourceReference = "t.me/test/1",
    totalBytes = totalBytes,
    downloadedBytes = downloadedBytes,
    status = status,
    priority = DownloadPriority.NORMAL,
    chunkLimit = 2,
    speedLimitKbps = 0,
    retryCount = 0,
    maxRetries = 3,
    destinationRelativePath = "Download/ConduitDM/$fileName",
    sha256Checksum = sha256,
    failureReason = null,
    category = DownloadCategory.VIDEO,
    queueOrder = queueOrder,
    startedAtMillis = startedAtMillis,
    createdAtMillis = 1_000L,
    updatedAtMillis = 2_000L
  )

  @Test
  fun cancelConfirmation_onlyRequiredWhenStartedOrInProgress() {
    assertFalse(DownloadActionSafety.shouldConfirmCancel(sampleTask(status = DownloadStatus.QUEUED)))
    assertFalse(DownloadActionSafety.shouldConfirmCancel(sampleTask(status = DownloadStatus.PAUSED)))
    assertFalse(DownloadActionSafety.shouldConfirmCancel(sampleTask(status = DownloadStatus.COMPLETED, downloadedBytes = 10_000L)))
    assertFalse(DownloadActionSafety.shouldConfirmCancel(sampleTask(status = DownloadStatus.CANCELLED, downloadedBytes = 5_000L)))

    assertTrue(DownloadActionSafety.shouldConfirmCancel(sampleTask(status = DownloadStatus.ACTIVE)))
    assertTrue(DownloadActionSafety.shouldConfirmCancel(sampleTask(status = DownloadStatus.PREPARING)))
    assertTrue(DownloadActionSafety.shouldConfirmCancel(sampleTask(status = DownloadStatus.VERIFYING)))
    assertTrue(DownloadActionSafety.shouldConfirmCancel(sampleTask(status = DownloadStatus.PAUSED, downloadedBytes = 1024L)))
    assertTrue(DownloadActionSafety.shouldConfirmCancel(sampleTask(status = DownloadStatus.QUEUED, startedAtMillis = 1234L)))
  }

  @Test
  fun cancelConfirmationMessage_mentionsDownloadedBytesWhenPresent() {
    val started = sampleTask(fileName = "archive.zip", status = DownloadStatus.ACTIVE, downloadedBytes = 4_096L)
    val msg = DownloadActionSafety.cancelConfirmationMessage(started)
    assertTrue(msg.contains("archive.zip"))
    assertTrue(msg.contains("4.0 KB") || msg.contains("4 KB"))

    val unstartedBytes = sampleTask(fileName = "doc.pdf", status = DownloadStatus.ACTIVE, downloadedBytes = 0L)
    val msg2 = DownloadActionSafety.cancelConfirmationMessage(unstartedBytes)
    assertTrue(msg2.contains("doc.pdf"))
    assertTrue(msg2.contains("stopped"))
  }

  @Test
  fun chunkProgressSummary_reportsAllStatesForTalkBackAndLegend() {
    val empty = summarizeChunks(emptyList())
    assertEquals(0, empty.total)
    assertEquals("No chunk segments", empty.accessibilityDescription)

    val mixed = summarizeChunks(
      listOf(
        ChunkState.COMPLETED,
        ChunkState.COMPLETED,
        ChunkState.ACTIVE,
        ChunkState.FAILED,
        ChunkState.PENDING,
        ChunkState.PENDING
      )
    )
    assertEquals(6, mixed.total)
    assertEquals(2, mixed.completed)
    assertEquals(1, mixed.active)
    assertEquals(1, mixed.failed)
    assertEquals(2, mixed.pending)
    assertEquals(
      "Chunk progress: 2 of 6 chunks completed, 1 active, 1 failed, 2 pending",
      mixed.accessibilityDescription
    )
    assertEquals("Done 2 · Active 1 · Failed 1 · Pending 2", mixed.compactBreakdown)
  }

  @Test
  fun authFormValidator_surfacesInlineErrorsAccurately() {
    assertNotNull(AuthFormValidator.validateOtpCode("", 5))
    assertNotNull(AuthFormValidator.validateOtpCode("123", 5))
    assertNotNull(AuthFormValidator.validateOtpCode("12ab", 5))
    assertNull(AuthFormValidator.validateOtpCode("12345", 5))

    assertNotNull(AuthFormValidator.validateEmailCode("", 6))
    assertNotNull(AuthFormValidator.validateEmailCode("12", 6))
    assertNull(AuthFormValidator.validateEmailCode("123456", 6))

    assertNotNull(AuthFormValidator.validatePassword(""))
    assertNull(AuthFormValidator.validatePassword("secret"))

    assertNotNull(AuthFormValidator.validateEmail(""))
    assertNotNull(AuthFormValidator.validateEmail("user example.com"))
    assertNotNull(AuthFormValidator.validateEmail("userexample.com"))
    assertNotNull(AuthFormValidator.validateEmail("@example.com"))
    assertNotNull(AuthFormValidator.validateEmail("user@example"))
    assertNotNull(AuthFormValidator.validateEmail("user@example."))
    assertNull(AuthFormValidator.validateEmail("  user@example.com  "))
  }

  @Test
  fun clearFinishedWithSnapshot_andUndoRestore_preservesTasksAndChunks() = runBlocking {
    val activeId = downloadRepository.saveTask(
      sampleTask(fileName = "active.bin", status = DownloadStatus.ACTIVE, queueOrder = 1)
    )
    val completedId = downloadRepository.saveTask(
      sampleTask(
        fileName = "done.bin",
        status = DownloadStatus.COMPLETED,
        downloadedBytes = 10_000L,
        queueOrder = 2,
        sha256 = "abcdef1234567890"
      )
    )
    val cancelledId = downloadRepository.saveTask(
      sampleTask(fileName = "cancelled.bin", status = DownloadStatus.CANCELLED, downloadedBytes = 2_000L, queueOrder = 3)
    )

    downloadRepository.replaceChunksForTask(
      completedId,
      listOf(
        DownloadChunkModel(
          taskId = completedId,
          chunkIndex = 0,
          startOffset = 0L,
          endOffset = 9_999L,
          writtenBytes = 10_000L,
          isComplete = true,
          checksumVerified = true,
          updatedAtMillis = 5_000L
        )
      )
    )

    val snapshot = downloadRepository.clearFinishedWithSnapshot()
    assertEquals(2, snapshot.count)
    val remainingAfterClear = downloadRepository.tasks.first()
    assertEquals(listOf(activeId), remainingAfterClear.map { it.id })
    assertTrue(downloadRepository.getChunksForTask(completedId).isEmpty())

    downloadRepository.restoreFinishedSnapshot(snapshot)
    val restoredTasks = downloadRepository.tasks.first()
    assertEquals(3, restoredTasks.size)
    val restoredCompleted = restoredTasks.first { it.id == completedId }
    assertEquals(DownloadStatus.COMPLETED, restoredCompleted.status)
    assertEquals("abcdef1234567890", restoredCompleted.sha256Checksum)
    assertEquals(2, restoredCompleted.queueOrder)
    assertTrue(restoredTasks.any { it.id == cancelledId && it.status == DownloadStatus.CANCELLED })

    val restoredChunks = downloadRepository.getChunksForTask(completedId)
    assertEquals(1, restoredChunks.size)
    assertTrue(restoredChunks.first().isComplete)
  }

  @Test
  fun themeTokens_meetWcagAaTextAndNonTextContrast() {
    // Dark theme text >= 4.5:1
    assertTextAa("Dark onSurface/background", DarkOnSurface, DarkBackground)
    assertTextAa("Dark onSurface/surface", DarkOnSurface, DarkSurface)
    assertTextAa("Dark muted/surface", DarkOnSurfaceMuted, DarkSurface)
    assertTextAa("Dark muted/surfaceVariant", DarkOnSurfaceMuted, DarkSurfaceVariant)
    assertTextAa("Dark primary/surface", DarkPrimary, DarkSurface)
    assertTextAa("Dark onPrimary/primary", DarkOnPrimary, DarkPrimary)
    assertTextAa("Dark onError/error", StatusOnErrorDark, StatusCrimsonDark)
    assertTextAa("Dark onErrorContainer/errorContainer", StatusOnErrorContainerDark, StatusCrimsonContainerDark)
    assertTextAa("Dark success pill", StatusEmeraldDark, StatusEmeraldContainerDark)
    assertTextAa("Dark warning pill", StatusAmberDark, StatusAmberContainerDark)
    assertTextAa("Dark danger pill", StatusCrimsonDark, StatusCrimsonContainerDark)
    assertTextAa("Dark danger banner blended", StatusCrimsonDark, blend(StatusCrimsonContainerDark, DarkBackground, 0.55f))
    assertTextAa("Dark danger inline blended", StatusCrimsonDark, blend(StatusCrimsonContainerDark, DarkSurfaceVariant, 0.60f))

    // Dark interactive outlines >= 3.0:1
    assertNonTextUi("Dark outline/background", DarkOutline, DarkBackground)
    assertNonTextUi("Dark outline/surface", DarkOutline, DarkSurface)
    assertNonTextUi("Dark outline/surfaceVariant", DarkOutline, DarkSurfaceVariant)

    // Light theme text >= 4.5:1
    assertTextAa("Light onSurface/background", LightOnSurface, LightBackground)
    assertTextAa("Light onSurface/surface", LightOnSurface, LightSurface)
    assertTextAa("Light muted/surface", LightOnSurfaceMuted, LightSurface)
    assertTextAa("Light muted/surfaceVariant", LightOnSurfaceMuted, LightSurfaceVariant)
    assertTextAa("Light primary/surface", LightPrimary, LightSurface)
    assertTextAa("Light onPrimary/primary", LightOnPrimary, LightPrimary)
    assertTextAa("Light onError/error", StatusOnErrorLight, StatusCrimsonLight)
    assertTextAa("Light onErrorContainer/errorContainer", StatusOnErrorContainerLight, StatusCrimsonContainerLight)
    assertTextAa("Light success pill", StatusEmeraldLight, StatusEmeraldContainerLight)
    assertTextAa("Light success surface", StatusEmeraldLight, LightSurface)
    assertTextAa("Light warning pill", StatusAmberLight, StatusAmberContainerLight)
    assertTextAa("Light warning surface", StatusAmberLight, LightSurface)
    assertTextAa("Light danger pill", StatusCrimsonLight, StatusCrimsonContainerLight)
    assertTextAa("Light danger banner blended", StatusCrimsonLight, blend(StatusCrimsonContainerLight, LightSurface, 0.55f))
    assertTextAa("Light danger inline blended", StatusCrimsonLight, blend(StatusCrimsonContainerLight, LightBackground, 0.60f))

    // Light interactive outlines >= 3.0:1
    assertNonTextUi("Light outline/background", LightOutline, LightBackground)
    assertNonTextUi("Light outline/surface", LightOutline, LightSurface)
    assertNonTextUi("Light outline/surfaceVariant", LightOutline, LightSurfaceVariant)

    // Accent presets onPrimary/primary >= 4.5:1
    assertTextAa("Dark Indigo onPrimary/primary", IndigoDarkOnPrimary, IndigoDarkPrimary)
    assertTextAa("Light Indigo onPrimary/primary", IndigoLightOnPrimary, IndigoLightPrimary)
    assertTextAa("Dark Emerald onPrimary/primary", EmeraldDarkOnPrimary, EmeraldDarkPrimary)
    assertTextAa("Light Emerald onPrimary/primary", EmeraldLightOnPrimary, EmeraldLightPrimary)
    assertTextAa("Dark Amber onPrimary/primary", AmberDarkOnPrimary, AmberDarkPrimary)
    assertTextAa("Light Amber onPrimary/primary", AmberLightOnPrimary, AmberLightPrimary)
  }

  private fun assertTextAa(label: String, fg: Color, bg: Color) {
    val ratio = contrastRatio(fg, bg)
    assertTrue("$label contrast $ratio is below 4.5:1", ratio >= 4.5)
  }

  private fun assertNonTextUi(label: String, fg: Color, bg: Color) {
    val ratio = contrastRatio(fg, bg)
    assertTrue("$label non-text contrast $ratio is below 3.0:1", ratio >= 3.0)
  }

  private fun blend(fg: Color, bg: Color, alpha: Float): Color {
    val inv = 1f - alpha
    return Color(
      red = fg.red * alpha + bg.red * inv,
      green = fg.green * alpha + bg.green * inv,
      blue = fg.blue * alpha + bg.blue * inv,
      alpha = 1f
    )
  }

  private fun relativeLuminance(color: Color): Double {
    fun channel(c: Float): Double {
      val v = c.toDouble()
      return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
  }

  private fun contrastRatio(a: Color, b: Color): Double {
    val l1 = relativeLuminance(a)
    val l2 = relativeLuminance(b)
    return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
  }
}
