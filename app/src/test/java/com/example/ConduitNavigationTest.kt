package com.example

import androidx.test.core.app.ActivityScenario
import com.example.ui.navigation.ConduitDestination
import com.example.ui.navigation.ConduitRoutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConduitNavigationTest {

  @Test
  fun destinations_haveUniqueRoutesAndCompletePartition() {
    val all = ConduitDestination.entries
    assertEquals(9, all.size)
    assertEquals(9, all.map { it.route }.toSet().size)
    assertEquals(4, ConduitDestination.primaryDestinations.size)
    assertEquals(5, ConduitDestination.secondaryDestinations.size)
    assertEquals(ConduitDestination.DASHBOARD, ConduitDestination.fromRoute("unknown_route"))
    assertEquals(ConduitDestination.LOGS, ConduitDestination.fromRoute(ConduitRoutes.ROUTE_LOGS))
    assertEquals(ConduitDestination.SETTINGS, ConduitDestination.fromRoute(ConduitRoutes.ROUTE_SETTINGS))
  }

  @Test
  fun mainActivity_launchesCleanly() {
    ActivityScenario.launch(MainActivity::class.java).use { scenario ->
      scenario.onActivity { activity ->
        assertTrue(!activity.isFinishing)
      }
    }
  }
}
