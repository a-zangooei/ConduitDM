package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.navigation.ConduitDestination
import com.example.ui.navigation.ConduitRoutes
import com.example.ui.screens.accounts.AccountsScreen
import com.example.ui.screens.dashboard.DashboardScreen
import com.example.ui.screens.downloads.DownloadsScreen
import com.example.ui.screens.files.FileManagerScreen
import com.example.ui.screens.logs.LogsScreen
import com.example.ui.screens.proxies.ProxiesScreen
import com.example.ui.screens.scheduler.SchedulerScreen
import com.example.domain.contracts.StorageAccessState
import com.example.domain.contracts.StorageErrorKind
import com.example.service.AndroidNotificationDispatcher
import com.example.service.NotificationNavigationTarget
import com.example.storage.StorageMonitor
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.screens.statistics.StatisticsScreen
import com.example.ui.screens.storage.StoragePermissionScreen
import com.example.ui.theme.ConduitTheme
import com.example.ui.theme.ConduitThemeExtras
import com.example.ui.viewmodel.AccountsViewModel
import com.example.ui.viewmodel.ConduitViewModelFactory
import com.example.ui.viewmodel.DashboardViewModel
import com.example.ui.viewmodel.DownloadsViewModel
import com.example.ui.viewmodel.FileManagerViewModel
import com.example.ui.viewmodel.LogsViewModel
import com.example.ui.viewmodel.MainViewModel
import com.example.ui.viewmodel.ProxiesViewModel
import com.example.ui.viewmodel.SchedulerViewModel
import com.example.ui.viewmodel.SettingsViewModel
import com.example.ui.viewmodel.StatisticsViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
  private lateinit var appContainer: AppContainer
  private val pendingNotificationTarget = MutableStateFlow<NotificationNavigationTarget?>(null)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    appContainer = (application as ConduitApplication).container
    val factory = ConduitViewModelFactory(appContainer)

    if (savedInstanceState == null) {
      pendingNotificationTarget.value = AndroidNotificationDispatcher.parseNavigationTarget(intent)
    }

    setContent {
      val mainVm: MainViewModel = viewModel(factory = factory)
      val settings by mainVm.settings.collectAsStateWithLifecycle()
      val navTarget by pendingNotificationTarget.collectAsStateWithLifecycle()

      ConduitTheme(
        themeMode = settings.themeMode,
        accentPreset = settings.accentPreset,
        dynamicColor = settings.dynamicColor
      ) {
        ConduitAppShell(
          factory = factory,
          storageMonitor = appContainer.storageMonitor,
          pendingNotificationTarget = navTarget,
          onNotificationTargetConsumed = { token ->
            if (pendingNotificationTarget.value?.token == token) {
              pendingNotificationTarget.value = null
            }
          }
        )
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    AndroidNotificationDispatcher.parseNavigationTarget(intent)?.let { target ->
      pendingNotificationTarget.value = target
    }
  }

  override fun onResume() {
    super.onResume()
    if (::appContainer.isInitialized) {
      appContainer.storageMonitor.refreshAccessState()
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConduitAppShell(
  factory: ConduitViewModelFactory,
  storageMonitor: StorageMonitor,
  pendingNotificationTarget: NotificationNavigationTarget? = null,
  onNotificationTargetConsumed: (String) -> Unit = {}
) {
  val navController = rememberNavController()
  val navBackStackEntry by navController.currentBackStackEntryAsState()
  val currentRoute = navBackStackEntry?.destination?.route ?: ConduitRoutes.ROUTE_DASHBOARD
  val currentDestination = ConduitDestination.fromRoute(currentRoute)
  val isStoragePermissionScreen = currentRoute == ConduitRoutes.ROUTE_STORAGE_PERMISSION
  val storageState by storageMonitor.accessState.collectAsStateWithLifecycle()

  val snackbarHostState = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()
  val showMessage: (String) -> Unit = { msg ->
    scope.launch {
      snackbarHostState.showSnackbar(msg)
    }
  }
  val showActionMessage: (String, String, () -> Unit) -> Unit = { msg, actionLabel, onAction ->
    scope.launch {
      snackbarHostState.currentSnackbarData?.dismiss()
      val result = snackbarHostState.showSnackbar(
        message = msg,
        actionLabel = actionLabel,
        withDismissAction = true,
        duration = SnackbarDuration.Long
      )
      if (result == SnackbarResult.ActionPerformed) {
        onAction()
      }
    }
  }

  var showMoreSheet by remember { mutableStateOf(false) }
  var lastConsumedNotificationToken by rememberSaveable { mutableStateOf<String?>(null) }
  var pendingDownloadsTaskId by rememberSaveable { mutableStateOf<Long?>(null) }
  var pendingDownloadsTaskToken by rememberSaveable { mutableStateOf<String?>(null) }

  val navigateTo: (ConduitDestination) -> Unit = { dest ->
    if (dest.route != currentRoute) {
      if (ConduitDestination.shouldPopToRootOnNavigate(dest)) {
        navController.navigate(dest.route) {
          popUpTo(ConduitRoutes.ROUTE_DASHBOARD) { saveState = true }
          launchSingleTop = true
          restoreState = true
        }
      } else {
        navController.navigate(dest.route) {
          launchSingleTop = true
        }
      }
    }
    showMoreSheet = false
  }

  LaunchedEffect(pendingNotificationTarget) {
    val target = pendingNotificationTarget ?: return@LaunchedEffect
    if (target.token == lastConsumedNotificationToken) {
      onNotificationTargetConsumed(target.token)
      return@LaunchedEffect
    }
    lastConsumedNotificationToken = target.token
    showMoreSheet = false

    if (target.route == ConduitRoutes.ROUTE_STORAGE_PERMISSION) {
      if (currentRoute != ConduitRoutes.ROUTE_STORAGE_PERMISSION) {
        navController.navigate(ConduitRoutes.ROUTE_STORAGE_PERMISSION) {
          launchSingleTop = true
        }
      }
    } else {
      val destination = ConduitDestination.fromRoute(target.route)
      navigateTo(destination)
      if (destination == ConduitDestination.DOWNLOADS && target.taskId != null && target.taskId > 0L) {
        pendingDownloadsTaskId = target.taskId
        pendingDownloadsTaskToken = target.token
      }
    }
    onNotificationTargetConsumed(target.token)
  }

  val canNavigateBack = navController.previousBackStackEntry != null &&
    (isStoragePermissionScreen || !currentDestination.isPrimaryTab)

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val isExpanded = maxWidth >= 600.dp

    Row(modifier = Modifier.fillMaxSize()) {
      if (isExpanded) {
        NavigationRail(
          modifier = Modifier
            .fillMaxHeight()
            .verticalScroll(rememberScrollState()),
          containerColor = MaterialTheme.colorScheme.surface
        ) {
          Spacer(modifier = Modifier.height(8.dp))
          ConduitDestination.entries.forEach { dest ->
            val selected = currentDestination == dest
            val destLabel = stringResource(dest.labelRes)
            NavigationRailItem(
              selected = selected,
              onClick = { navigateTo(dest) },
              icon = {
                Icon(
                  imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                  contentDescription = destLabel
                )
              },
              label = { Text(destLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
              modifier = Modifier.testTag("rail_${dest.route}")
            )
          }
        }
      }

      Scaffold(
        modifier = Modifier.weight(1f).fillMaxHeight(),
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
          TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(
              containerColor = MaterialTheme.colorScheme.background,
              titleContentColor = MaterialTheme.colorScheme.onBackground
            ),
            navigationIcon = {
              if (canNavigateBack) {
                IconButton(
                  onClick = { navController.popBackStack() },
                  modifier = Modifier.testTag("topbar_back_button")
                ) {
                  Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back)
                  )
                }
              }
            },
            title = {
              Column {
                Text(
                  text = if (isStoragePermissionScreen) {
                    stringResource(R.string.nav_storage_access)
                  } else {
                    stringResource(currentDestination.labelRes)
                  },
                  style = MaterialTheme.typography.headlineSmall,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis
                )
                Text(
                  text = if (isStoragePermissionScreen) {
                    stringResource(R.string.nav_storage_subtitle)
                  } else {
                    stringResource(currentDestination.subtitleRes)
                  },
                  style = MaterialTheme.typography.bodySmall,
                  color = ConduitThemeExtras.colors.mutedText,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis
                )
              }
            }
          )
        },
        bottomBar = {
          if (!isExpanded) {
            NavigationBar(
              containerColor = MaterialTheme.colorScheme.surface
            ) {
              ConduitDestination.primaryDestinations.forEach { dest ->
                val selected = currentDestination == dest
                val destLabel = stringResource(dest.labelRes)
                NavigationBarItem(
                  selected = selected,
                  onClick = { navigateTo(dest) },
                  icon = {
                    Icon(
                      imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                      contentDescription = destLabel
                    )
                  },
                  label = {
                    Text(
                      text = destLabel,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis
                    )
                  },
                  modifier = Modifier.testTag("nav_${dest.route}")
                )
              }
              val moreSelected = !currentDestination.isPrimaryTab
              val moreLabel = stringResource(R.string.nav_more)
              NavigationBarItem(
                selected = moreSelected,
                onClick = { showMoreSheet = true },
                icon = {
                  Icon(
                    imageVector = if (moreSelected) Icons.Filled.Menu else Icons.Outlined.Menu,
                    contentDescription = stringResource(R.string.more_sections_title)
                  )
                },
                label = { Text(moreLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier.testTag("nav_more")
              )
            }
          }
        }
      ) { innerPadding ->
        Surface(
          modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding),
          color = MaterialTheme.colorScheme.background
        ) {
          Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
          ) {
            if (!isStoragePermissionScreen && storageState !is StorageAccessState.Ready) {
              val (bannerTitle, bannerBody, bannerAction, bannerCd, isErrorState) = when (val st = storageState) {
                is StorageAccessState.PermissionRequired -> {
                  if (st.requiresAllFilesSettings) {
                    val title = stringResource(R.string.storage_banner_perm_all_title)
                    StorageBannerCopy(
                      title = title,
                      body = stringResource(R.string.storage_banner_perm_all_body),
                      action = stringResource(R.string.storage_banner_perm_all_action),
                      contentDescription = title,
                      isError = false
                    )
                  } else {
                    val title = stringResource(R.string.storage_banner_perm_legacy_title)
                    StorageBannerCopy(
                      title = title,
                      body = stringResource(R.string.storage_banner_perm_legacy_body),
                      action = stringResource(R.string.storage_banner_perm_legacy_action),
                      contentDescription = title,
                      isError = false
                    )
                  }
                }
                is StorageAccessState.Error -> {
                  val heading = when (st.errorKind) {
                    StorageErrorKind.VOLUME_UNAVAILABLE -> stringResource(R.string.storage_banner_err_unavailable)
                    StorageErrorKind.DIRECTORY_ACCESS_FAILED -> stringResource(R.string.storage_banner_err_folder)
                    StorageErrorKind.WRITE_PROBE_FAILED -> stringResource(R.string.storage_banner_err_write)
                    StorageErrorKind.UNKNOWN -> stringResource(R.string.storage_banner_err_unknown)
                  }
                  StorageBannerCopy(
                    title = heading,
                    body = st.message,
                    action = stringResource(R.string.storage_banner_err_action),
                    contentDescription = heading,
                    isError = true
                  )
                }
                is StorageAccessState.Ready -> StorageBannerCopy("", "", "", "", false)
              }
              Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                  .fillMaxWidth()
                  .widthIn(max = 880.dp)
                  .padding(horizontal = 16.dp, vertical = 8.dp)
                  .testTag("storage_permission_banner")
              ) {
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                  Icon(
                    imageVector = if (isErrorState) Icons.Filled.Warning else Icons.Filled.FolderOpen,
                    contentDescription = bannerCd,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(20.dp)
                  )
                  Column(modifier = Modifier.weight(1f)) {
                    Text(
                      text = bannerTitle,
                      style = MaterialTheme.typography.labelLarge,
                      color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Text(
                      text = bannerBody,
                      style = MaterialTheme.typography.bodySmall,
                      color = MaterialTheme.colorScheme.onErrorContainer,
                      maxLines = 2,
                      overflow = TextOverflow.Ellipsis
                    )
                  }
                  Button(
                    onClick = {
                      navController.navigate(ConduitRoutes.ROUTE_STORAGE_PERMISSION) {
                        launchSingleTop = true
                      }
                    },
                    modifier = Modifier.testTag("storage_banner_grant_button")
                  ) {
                    Text(bannerAction)
                  }
                }
              }
            }
            NavHost(
              navController = navController,
              startDestination = ConduitRoutes.ROUTE_DASHBOARD,
              modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 880.dp)
            ) {
              composable(ConduitRoutes.ROUTE_DASHBOARD) {
                val vm: DashboardViewModel = viewModel(factory = factory)
                DashboardScreen(viewModel = vm, onNavigate = navigateTo)
              }
              composable(ConduitRoutes.ROUTE_DOWNLOADS) {
                val vm: DownloadsViewModel = viewModel(factory = factory)
                DownloadsScreen(
                  viewModel = vm,
                  onMessage = showMessage,
                  onActionMessage = showActionMessage,
                  pendingOpenTaskId = pendingDownloadsTaskId,
                  pendingOpenTaskToken = pendingDownloadsTaskToken,
                  onPendingTaskConsumed = { consumedToken ->
                    if (pendingDownloadsTaskToken == consumedToken) {
                      pendingDownloadsTaskId = null
                      pendingDownloadsTaskToken = null
                    }
                  }
                )
              }
              composable(ConduitRoutes.ROUTE_ACCOUNTS) {
                val vm: AccountsViewModel = viewModel(factory = factory)
                AccountsScreen(viewModel = vm, onMessage = showMessage)
              }
              composable(ConduitRoutes.ROUTE_PROXIES) {
                val vm: ProxiesViewModel = viewModel(factory = factory)
                ProxiesScreen(viewModel = vm, onMessage = showMessage)
              }
              composable(ConduitRoutes.ROUTE_SCHEDULER) {
                val vm: SchedulerViewModel = viewModel(factory = factory)
                SchedulerScreen(viewModel = vm, onMessage = showMessage)
              }
              composable(ConduitRoutes.ROUTE_FILE_MANAGER) {
                val vm: FileManagerViewModel = viewModel(factory = factory)
                FileManagerScreen(viewModel = vm, onMessage = showMessage)
              }
              composable(ConduitRoutes.ROUTE_STATISTICS) {
                val vm: StatisticsViewModel = viewModel(factory = factory)
                StatisticsScreen(viewModel = vm)
              }
              composable(ConduitRoutes.ROUTE_LOGS) {
                val vm: LogsViewModel = viewModel(factory = factory)
                LogsScreen(viewModel = vm, onMessage = showMessage)
              }
              composable(ConduitRoutes.ROUTE_SETTINGS) {
                val vm: SettingsViewModel = viewModel(factory = factory)
                SettingsScreen(viewModel = vm, onMessage = showMessage)
              }
              composable(ConduitRoutes.ROUTE_STORAGE_PERMISSION) {
                StoragePermissionScreen(
                  accessState = storageState,
                  onRefresh = {
                    val refreshed = storageMonitor.refreshAccessState()
                    if (refreshed is StorageAccessState.Ready) {
                      navController.popBackStack()
                    }
                    refreshed
                  },
                  onOpenSettings = {
                    navController.navigate(ConduitRoutes.ROUTE_SETTINGS) {
                      launchSingleTop = true
                    }
                  },
                  onMessage = showMessage
                )
              }
            }
          }
        }
      }
    }
  }

  if (showMoreSheet) {
    ModalBottomSheet(
      onDismissRequest = { showMoreSheet = false },
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .navigationBarsPadding()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        Text(
          text = stringResource(R.string.more_sections_title),
          style = MaterialTheme.typography.headlineSmall,
          modifier = Modifier.padding(bottom = 4.dp)
        )
        ConduitDestination.secondaryDestinations.forEach { dest ->
          val selected = currentDestination == dest
          val destLabel = stringResource(dest.labelRes)
          val destSubtitle = stringResource(dest.subtitleRes)
          Surface(
            onClick = { navigateTo(dest) },
            shape = MaterialTheme.shapes.medium,
            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = 48.dp)
              .testTag("more_${dest.route}")
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
              Icon(
                imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                contentDescription = destLabel,
                tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = destLabel,
                  style = MaterialTheme.typography.titleSmall,
                  color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                )
                Text(
                  text = destSubtitle,
                  style = MaterialTheme.typography.bodySmall,
                  color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f) else ConduitThemeExtras.colors.mutedText
                )
              }
            }
          }
        }
        Spacer(modifier = Modifier.height(12.dp))
      }
    }
  }
}

private data class StorageBannerCopy(
  val title: String,
  val body: String,
  val action: String,
  val contentDescription: String,
  val isError: Boolean
)
