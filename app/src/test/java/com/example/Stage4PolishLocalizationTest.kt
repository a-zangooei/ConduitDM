package com.example

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.example.service.AndroidNotificationDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Stage4PolishLocalizationTest {

  private lateinit var context: Context

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
  }

  @Test
  fun rtlSupportIsEnabledInManifest() {
    val flags = context.applicationInfo.flags
    assertTrue(
      "AndroidManifest must enable android:supportsRtl=\"true\" for future RTL/Persian localization",
      (flags and ApplicationInfo.FLAG_SUPPORTS_RTL) != 0
    )
  }

  @Test
  fun truePluralResourcesAvoidPseudoPluralsAndInflectOneVsOther() {
    val res = context.resources

    val singleIntPlurals = listOf(
      R.plurals.active_downloads_title,
      R.plurals.home_downloading_files,
      R.plurals.home_waiting_downloads,
      R.plurals.home_queued_downloads,
      R.plurals.home_paused_downloads,
      R.plurals.home_failed_downloads,
      R.plurals.home_waiting_tasks,
      R.plurals.downloads_retry_queued_msg,
      R.plurals.downloads_cleared_msg,
      R.plurals.downloads_restored_msg,
      R.plurals.files_cleaned_count,
      R.plurals.stats_history_records,
      R.plurals.stats_active_failures,
      R.plurals.stats_rotations,
      R.plurals.proxies_imported_count,
      R.plurals.proxies_rotation_switches,
      R.plurals.proxies_latency_samples,
      R.plurals.notif_queue_completed_body
    )

    singleIntPlurals.forEach { pluralId ->
      val one = res.getQuantityString(pluralId, 1, 1)
      val two = res.getQuantityString(pluralId, 2, 2)
      val zero = res.getQuantityString(pluralId, 0, 0)
      assertNotEquals("Plural ${res.getResourceEntryName(pluralId)} should differ for 1 vs 2", one, two)
      listOf(zero, one, two).forEach { text ->
        assertFalse("Pseudo-plural found in $text", text.contains("(s)") || text.contains("(es)") || text.contains("(ies)"))
      }
    }

    assertEquals("Download 1 file", res.getQuantityString(R.plurals.home_downloading_files, 1, 1).replace("Downloading", "Download"))
    assertEquals("1 active failure", res.getQuantityString(R.plurals.stats_active_failures, 1, 1))
    assertEquals("3 active failures", res.getQuantityString(R.plurals.stats_active_failures, 3, 3))
    assertEquals("1 switch", res.getQuantityString(R.plurals.proxies_rotation_switches, 1, 1))
    assertEquals("4 switches", res.getQuantityString(R.plurals.proxies_rotation_switches, 4, 4))
    assertEquals("1 sample", res.getQuantityString(R.plurals.proxies_latency_samples, 1, 1))
    assertEquals("5 samples", res.getQuantityString(R.plurals.proxies_latency_samples, 5, 5))

    // Multi-argument plurals
    assertEquals("24 MB free · 1 file", res.getQuantityString(R.plurals.home_storage_summary, 1, "24 MB", 1))
    assertEquals("24 MB free · 3 files", res.getQuantityString(R.plurals.home_storage_summary, 3, "24 MB", 3))
    assertEquals("1 active transfer at 2 MB/s.", res.getQuantityString(R.plurals.downloads_active_transfers_banner, 1, 1, "2 MB/s"))
    assertEquals("3 active transfers at 2 MB/s.", res.getQuantityString(R.plurals.downloads_active_transfers_banner, 3, 3, "2 MB/s"))
    assertEquals("Copied 1 selected log line", res.getQuantityString(R.plurals.logs_copied_count, 1, 1, "selected"))
    assertEquals("Copied 4 filtered log lines", res.getQuantityString(R.plurals.logs_copied_count, 4, 4, "filtered"))
    assertEquals("Exported 1 redacted log as JSON", res.getQuantityString(R.plurals.logs_exported_count, 1, 1, "JSON"))
    assertEquals("Exported 2 redacted logs as CSV", res.getQuantityString(R.plurals.logs_exported_count, 2, 2, "CSV"))
  }

  @Test
  fun plainEnglishNetworkPillsAndAccurateStorageCopyAreConfigured() {
    assertEquals("Telegram Verified", context.getString(R.string.status_telegram_verified))
    assertEquals("Proxy Reachable", context.getString(R.string.status_proxy_reachable))
    assertEquals("Not Checked", context.getString(R.string.status_not_checked))
    assertEquals("Tunnel · Telegram Verified", context.getString(R.string.status_tunnel_telegram_verified))
    assertEquals("Clean Leftover Files", context.getString(R.string.files_clean_leftover_label))

    val storageStrings = listOf(
      context.getString(R.string.storage_architecture_note),
      context.getString(R.string.files_directory_summary),
      context.getString(R.string.storage_how_it_works),
      context.getString(R.string.settings_storage_heading),
      context.getString(R.string.settings_storage_body)
    )
    storageStrings.forEach { copy ->
      assertTrue("Storage copy should reference Download/ConduitDM/: $copy", copy.contains("Download/ConduitDM/"))
      assertFalse("Storage copy must not contain outdated Scoped Download text: $copy", copy.contains("Scoped Download"))
      assertFalse("Storage copy must not contain outdated MediaStore export wording: $copy", copy.contains("MediaStore"))
    }
    assertTrue(
      context.getString(R.string.storage_architecture_note).contains("Download/ConduitDM/.tdlib/")
    )
  }

  @Test
  fun customMonochromeNotificationIconsExistAndLoadCleanly() {
    val iconIds = listOf(
      R.drawable.ic_stat_conduit_download,
      R.drawable.ic_stat_conduit_done,
      R.drawable.ic_stat_conduit_alert,
      R.drawable.ic_stat_conduit_tunnel,
      R.drawable.ic_stat_conduit_sync,
      R.drawable.ic_stat_conduit_schedule
    )
    iconIds.forEach { resId ->
      val drawable = ContextCompat.getDrawable(context, resId)
      assertNotNull("Expected custom monochrome notification icon for ${context.resources.getResourceEntryName(resId)}", drawable)
    }

    AndroidNotificationDispatcher.ensureChannels(context)
    AndroidNotificationDispatcher(context)
  }
}
