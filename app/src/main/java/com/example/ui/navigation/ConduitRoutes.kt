package com.example.ui.navigation

import androidx.annotation.StringRes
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
import com.example.R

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
  @StringRes val labelRes: Int,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
  val isPrimaryTab: Boolean,
  val subtitle: String,
  @StringRes val subtitleRes: Int
) {
  DASHBOARD(
    route = ConduitRoutes.ROUTE_DASHBOARD,
    label = "Home",
    shortLabel = "Home",
    labelRes = R.string.nav_home,
    selectedIcon = Icons.Filled.Dashboard,
    unselectedIcon = Icons.Outlined.Dashboard,
    isPrimaryTab = true,
    subtitle = "Active transfers & queue status",
    subtitleRes = R.string.nav_sub_home
  ),
  DOWNLOADS(
    route = ConduitRoutes.ROUTE_DOWNLOADS,
    label = "Downloads",
    shortLabel = "Downloads",
    labelRes = R.string.nav_downloads,
    selectedIcon = Icons.Filled.Download,
    unselectedIcon = Icons.Outlined.Download,
    isPrimaryTab = true,
    subtitle = "Queue, priority & retry policies",
    subtitleRes = R.string.nav_sub_downloads
  ),
  ACCOUNTS(
    route = ConduitRoutes.ROUTE_ACCOUNTS,
    label = "Accounts",
    shortLabel = "Accounts",
    labelRes = R.string.nav_accounts,
    selectedIcon = Icons.Filled.AccountCircle,
    unselectedIcon = Icons.Outlined.AccountCircle,
    isPrimaryTab = true,
    subtitle = "Telegram credentials & sessions",
    subtitleRes = R.string.nav_sub_accounts
  ),
  PROXIES(
    route = ConduitRoutes.ROUTE_PROXIES,
    label = "Proxies",
    shortLabel = "Proxies",
    labelRes = R.string.nav_proxies,
    selectedIcon = Icons.Filled.Lan,
    unselectedIcon = Icons.Outlined.Lan,
    isPrimaryTab = true,
    subtitle = "Telegram proxies & encrypted tunnels",
    subtitleRes = R.string.nav_sub_proxies
  ),
  SCHEDULER(
    route = ConduitRoutes.ROUTE_SCHEDULER,
    label = "Scheduler",
    shortLabel = "Scheduler",
    labelRes = R.string.nav_scheduler,
    selectedIcon = Icons.Filled.Schedule,
    unselectedIcon = Icons.Outlined.Schedule,
    isPrimaryTab = false,
    subtitle = "Automated windows & caps",
    subtitleRes = R.string.nav_sub_scheduler
  ),
  FILE_MANAGER(
    route = ConduitRoutes.ROUTE_FILE_MANAGER,
    label = "Files",
    shortLabel = "Files",
    labelRes = R.string.nav_files,
    selectedIcon = Icons.Filled.Folder,
    unselectedIcon = Icons.Outlined.Folder,
    isPrimaryTab = false,
    subtitle = "Public Download/ConduitDM folder",
    subtitleRes = R.string.nav_sub_files
  ),
  STATISTICS(
    route = ConduitRoutes.ROUTE_STATISTICS,
    label = "Statistics",
    shortLabel = "Statistics",
    labelRes = R.string.nav_statistics,
    selectedIcon = Icons.Filled.BarChart,
    unselectedIcon = Icons.Outlined.BarChart,
    isPrimaryTab = false,
    subtitle = "Throughput & reliability totals",
    subtitleRes = R.string.nav_sub_statistics
  ),
  LOGS(
    route = ConduitRoutes.ROUTE_LOGS,
    label = "Logs",
    shortLabel = "Logs",
    labelRes = R.string.nav_logs,
    selectedIcon = Icons.Filled.Terminal,
    unselectedIcon = Icons.Outlined.Terminal,
    isPrimaryTab = false,
    subtitle = "Redacted diagnostic stream",
    subtitleRes = R.string.nav_sub_logs
  ),
  SETTINGS(
    route = ConduitRoutes.ROUTE_SETTINGS,
    label = "Settings",
    shortLabel = "Settings",
    labelRes = R.string.nav_settings,
    selectedIcon = Icons.Filled.Settings,
    unselectedIcon = Icons.Outlined.Settings,
    isPrimaryTab = false,
    subtitle = "Theme, limits & diagnostics",
    subtitleRes = R.string.nav_sub_settings
  );

  companion object {
    val primaryDestinations: List<ConduitDestination> = entries.filter { it.isPrimaryTab }
    val secondaryDestinations: List<ConduitDestination> = entries.filterNot { it.isPrimaryTab }
    fun fromRoute(route: String?): ConduitDestination =
      entries.firstOrNull { it.route == route } ?: DASHBOARD
    fun shouldPopToRootOnNavigate(destination: ConduitDestination): Boolean = destination.isPrimaryTab
  }
}
