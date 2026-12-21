package com.example.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.ui.graphics.vector.ImageVector

object ConduitRoutes {
  const val ROUTE_DASHBOARD = "dashboard"
  const val ROUTE_DOWNLOADS = "downloads"
  const val ROUTE_ACCOUNTS = "accounts"
  const val ROUTE_PROXIES = "proxies"
  const val ROUTE_SCHEDULER = "scheduler"
  const val ROUTE_FILE_MANAGER = "file_manager"
  const val ROUTE_STATISTICS = "statistics"
  const val ROUTE_LOGS = "logs"
  const val ROUTE_SETTINGS = "settings"
  const val ROUTE_STORAGE_PERMISSION = "storage_permission"
}

enum class ConduitDestination(
  val route: String,
  val label: String,
  val shortLabel: String,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
  val isPrimaryTab: Boolean,
  val subtitle: String
) {
  DASHBOARD(
    route = ConduitRoutes.ROUTE_DASHBOARD,
    label = "Home",
    shortLabel = "Home",
    selectedIcon = Icons.Filled.Dashboard,
    unselectedIcon = Icons.Outlined.Dashboard,
    isPrimaryTab = true,
    subtitle = "Active transfers & queue status"
  ),
  DOWNLOADS(
    route = ConduitRoutes.ROUTE_DOWNLOADS,
    label = "Downloads",
    shortLabel = "Downloads",
    selectedIcon = Icons.Filled.Download,
    unselectedIcon = Icons.Outlined.Download,
    isPrimaryTab = true,
    subtitle = "Queue, priority & retry policies"
  ),
  ACCOUNTS(
    route = ConduitRoutes.ROUTE_ACCOUNTS,
    label = "Accounts",
    shortLabel = "Accounts",
    selectedIcon = Icons.Filled.AccountCircle,
    unselectedIcon = Icons.Outlined.AccountCircle,
    isPrimaryTab = true,
    subtitle = "Telegram credentials & sessions"
  ),
  PROXIES(
    route = ConduitRoutes.ROUTE_PROXIES,
    label = "Proxies",
    shortLabel = "Proxies",
    selectedIcon = Icons.Filled.Lan,
    unselectedIcon = Icons.Outlined.Lan,
    isPrimaryTab = true,
    subtitle = "MTProto, SOCKS5, HTTP & tunnels"
  ),
  SCHEDULER(
    route = ConduitRoutes.ROUTE_SCHEDULER,
    label = "Scheduler",
    shortLabel = "Scheduler",
    selectedIcon = Icons.Filled.Schedule,
    unselectedIcon = Icons.Outlined.Schedule,
    isPrimaryTab = false,
    subtitle = "Automated windows & caps"
  ),
  FILE_MANAGER(
    route = ConduitRoutes.ROUTE_FILE_MANAGER,
    label = "Files",
    shortLabel = "Files",
    selectedIcon = Icons.Filled.Folder,
    unselectedIcon = Icons.Outlined.Folder,
    isPrimaryTab = false,
    subtitle = "Public Download/ConduitDM"
  ),
  STATISTICS(
    route = ConduitRoutes.ROUTE_STATISTICS,
    label = "Statistics",
    shortLabel = "Statistics",
    selectedIcon = Icons.Filled.BarChart,
    unselectedIcon = Icons.Outlined.BarChart,
    isPrimaryTab = false,
    subtitle = "Throughput & reliability totals"
  ),
  LOGS(
    route = ConduitRoutes.ROUTE_LOGS,
    label = "Logs",
    shortLabel = "Logs",
    selectedIcon = Icons.Filled.Terminal,
    unselectedIcon = Icons.Outlined.Terminal,
    isPrimaryTab = false,
    subtitle = "Redacted diagnostic stream"
  ),
  SETTINGS(
    route = ConduitRoutes.ROUTE_SETTINGS,
    label = "Settings",
    shortLabel = "Settings",
    selectedIcon = Icons.Filled.Settings,
    unselectedIcon = Icons.Outlined.Settings,
    isPrimaryTab = false,
    subtitle = "Theme, limits & diagnostics"
  );

  companion object {
    val primaryDestinations: List<ConduitDestination> = entries.filter { it.isPrimaryTab }
    val secondaryDestinations: List<ConduitDestination> = entries.filterNot { it.isPrimaryTab }
    fun fromRoute(route: String?): ConduitDestination =
      entries.firstOrNull { it.route == route } ?: DASHBOARD
    fun shouldPopToRootOnNavigate(destination: ConduitDestination): Boolean = destination.isPrimaryTab
  }
}
