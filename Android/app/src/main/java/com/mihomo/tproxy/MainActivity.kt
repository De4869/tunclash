package com.mihomo.tproxy

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.mihomo.tproxy.ui.AddProfileDialog
import com.mihomo.tproxy.ui.AppsScreen
import com.mihomo.tproxy.ui.ConnectionsScreen
import com.mihomo.tproxy.ui.DiagnosticsScreen
import com.mihomo.tproxy.ui.ExpressiveLoadingIndicator
import com.mihomo.tproxy.ui.HomeScreen
import com.mihomo.tproxy.ui.LogsScreen
import com.mihomo.tproxy.ui.RulesScreen
import com.mihomo.tproxy.ui.NodesScreen
import com.mihomo.tproxy.ui.SettingsScreen
import com.mihomo.tproxy.ui.SubsScreen
import com.mihomo.tproxy.ui.TestScreen
import com.mihomo.tproxy.ui.TunClashTheme
import com.mihomo.tproxy.ui.expressivePressScale
import com.mihomo.tproxy.vm.AppViewModelFactory
import com.mihomo.tproxy.vm.ConnectionsViewModel
import com.mihomo.tproxy.vm.HomeViewModel
import com.mihomo.tproxy.vm.LogsViewModel
import com.mihomo.tproxy.vm.RulesViewModel
import com.mihomo.tproxy.vm.NodesViewModel
import com.mihomo.tproxy.vm.SettingsViewModel
import com.mihomo.tproxy.vm.SubsViewModel
import com.mihomo.tproxy.vm.TestViewModel

object Routes {
    const val HOME = "home"
    const val NODES = "nodes"
    const val SUBS = "subs"
    const val SETTINGS = "settings"
    const val SETTINGS_GROUP = "settings/{group}"
    const val LOGS = "logs"
    const val APPS = "apps"
    const val TEST = "test"
    const val CONNECTIONS = "connections"
    const val DIAGNOSTICS = "diagnostics"
    const val RULES = "rules"

    val topLevel = listOf(HOME, NODES, SUBS, SETTINGS)

    fun settingsGroup(group: String): String = "settings/$group"
}

class MainActivity : ComponentActivity() {
    private val pendingProfileUrl = mutableStateOf("")

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingProfileUrl.value = intent.getStringExtra(AutomationContract.EXTRA_PENDING_PROFILE_URL).orEmpty()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        val factory = AppViewModelFactory(appContainer)
        pendingProfileUrl.value = intent?.getStringExtra(AutomationContract.EXTRA_PENDING_PROFILE_URL).orEmpty()
        setContent {
            AppRoot(
                factory = factory,
                initialScreen = intent?.getStringExtra("screen") ?: "",
                pendingProfileUrl = pendingProfileUrl,
                onPendingProfileConsumed = { pendingProfileUrl.value = "" }
            )
        }
    }
}

@Composable
fun AppRoot(
    factory: AppViewModelFactory,
    initialScreen: String = "",
    pendingProfileUrl: androidx.compose.runtime.State<String> = mutableStateOf(""),
    onPendingProfileConsumed: () -> Unit = {}
) {
    val homeVm: HomeViewModel = viewModel(factory = factory)
    val nodesVm: NodesViewModel = viewModel(factory = factory)
    val subsVm: SubsViewModel = viewModel(factory = factory)
    val settingsVm: SettingsViewModel = viewModel(factory = factory)
    val logsVm: LogsViewModel = viewModel(factory = factory)
    val testVm: TestViewModel = viewModel(factory = factory)
    val connectionsVm: ConnectionsViewModel = viewModel(factory = factory)
    val rulesVm: RulesViewModel = viewModel(factory = factory)

    val coreState by homeVm.coreState.collectAsStateWithLifecycle()
    val settings by homeVm.settings.collectAsStateWithLifecycle()
    val profiles by homeVm.profiles.collectAsStateWithLifecycle()

    val systemDark = isSystemInDarkTheme()
    val dark = when (settings.themeMode) {
        "dark" -> true
        "light" -> false
        else -> systemDark
    }

    val activity = LocalContext.current as? ComponentActivity
    LaunchedEffect(dark) {
        activity?.enableEdgeToEdge(
            statusBarStyle = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        )
    }

    TunClashTheme(darkTheme = dark, dynamicColor = settings.dynamicColor) {
        LifecycleStartEffect(homeVm) {
            homeVm.setForeground(true)
            onStopOrDispose { homeVm.setForeground(false) }
        }

        val navController = rememberNavController()
        val backStack by navController.currentBackStackEntryAsState()
        val currentRoute = backStack?.destination?.route ?: Routes.HOME

        var showAdd by remember { mutableStateOf(false) }
    LaunchedEffect(pendingProfileUrl.value) {
        if (pendingProfileUrl.value.isNotBlank()) showAdd = true
    }
        var firstRunHandled by rememberSaveable { mutableStateOf(false) }
        var notifPrompted by rememberSaveable { mutableStateOf(false) }
        var toastMessage by remember { mutableStateOf<String?>(null) }
        var toastToken by remember { mutableLongStateOf(0L) }

        val ctx = LocalContext.current
        val notifPermLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) HandoffNotifier.ensureChannel(ctx)
        }

        LaunchedEffect(coreState.ready, settings.notifyNetworkSwitch) {
            if (coreState.ready && settings.notifyNetworkSwitch && !notifPrompted &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !HandoffNotifier.hasPermission(ctx)
            ) {
                notifPrompted = true
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else if (HandoffNotifier.hasPermission(ctx)) {
                HandoffNotifier.ensureChannel(ctx)
            }
        }

        fun switchTab(route: String) {
            navController.navigate(route) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }

        LaunchedEffect(initialScreen) {
            when (initialScreen) {
                "test" -> navController.navigate(Routes.TEST)
                "nodes" -> switchTab(Routes.NODES)
                "subs" -> switchTab(Routes.SUBS)
                "settings" -> switchTab(Routes.SETTINGS)
                "logs" -> navController.navigate(Routes.LOGS)
                "apps" -> navController.navigate(Routes.APPS)
                "connections" -> navController.navigate(Routes.CONNECTIONS)
                "diagnostics" -> navController.navigate(Routes.DIAGNOSTICS)
                "rules" -> navController.navigate(Routes.RULES)
            }
        }

        LaunchedEffect(coreState.ready, profiles.size) {
            if (coreState.ready && coreState.rootOk && !firstRunHandled && profiles.isEmpty()) {
                firstRunHandled = true
                showAdd = true
            }
        }

        LaunchedEffect(homeVm) {
            homeVm.messages.collect { msg ->
                toastMessage = msg
                toastToken++
            }
        }
        LaunchedEffect(toastToken) {
            val current = toastMessage ?: return@LaunchedEffect
            val isError = isErrorToast(current)
            delay(if (isError) 3600L else 2200L)
            if (toastMessage == current) toastMessage = null
        }

        val showBottomBar = currentRoute in Routes.topLevel
        val activeTab = Routes.topLevel.indexOf(currentRoute).coerceAtLeast(0)

        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface
        ) {
            Box(Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.statusBars)
                ) {
                    val tabEnterSpring = spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = 0.88f, stiffness = 460f)
                    val subEnterSpring = spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = 0.86f, stiffness = 420f)

                    Box(Modifier.weight(1f)) {
                        NavHost(
                            navController = navController,
                            startDestination = Routes.HOME,
                            enterTransition = {
                                val from = Routes.topLevel.indexOf(initialState.destination.route)
                                val to = Routes.topLevel.indexOf(targetState.destination.route)
                                if (from >= 0 && to >= 0 && from != to) {
                                    val dir = if (to > from) 1 else -1
                                    slideInHorizontally(tabEnterSpring) { (it * 0.08f * dir).toInt() } +
                                        fadeIn(tween(240, easing = FastOutSlowInEasing))
                                } else {
                                    fadeIn(tween(220, easing = FastOutSlowInEasing))
                                }
                            },
                            exitTransition = {
                                val from = Routes.topLevel.indexOf(initialState.destination.route)
                                val to = Routes.topLevel.indexOf(targetState.destination.route)
                                if (from >= 0 && to >= 0 && from != to) {
                                    val dir = if (to > from) 1 else -1
                                    slideOutHorizontally(tabEnterSpring) { (-it * 0.06f * dir).toInt() } +
                                        fadeOut(tween(170, easing = FastOutLinearInEasing))
                                } else {
                                    fadeOut(tween(160, easing = FastOutLinearInEasing))
                                }
                            },
                            popEnterTransition = {
                                val from = Routes.topLevel.indexOf(initialState.destination.route)
                                val to = Routes.topLevel.indexOf(targetState.destination.route)
                                if (from >= 0 && to >= 0 && from != to) {
                                    val dir = if (to > from) 1 else -1
                                    slideInHorizontally(tabEnterSpring) { (it * 0.08f * dir).toInt() } +
                                        fadeIn(tween(240, easing = FastOutSlowInEasing))
                                } else {
                                    slideInHorizontally(subEnterSpring) { -(it * 0.12f).toInt() } +
                                        fadeIn(tween(220, easing = FastOutSlowInEasing))
                                }
                            },
                            popExitTransition = {
                                val from = Routes.topLevel.indexOf(initialState.destination.route)
                                val to = Routes.topLevel.indexOf(targetState.destination.route)
                                if (from >= 0 && to >= 0 && from != to) {
                                    val dir = if (to > from) 1 else -1
                                    slideOutHorizontally(tabEnterSpring) { (-it * 0.06f * dir).toInt() } +
                                        fadeOut(tween(170, easing = FastOutLinearInEasing))
                                } else {
                                    slideOutHorizontally(subEnterSpring) { (it * 0.25f).toInt() } +
                                        fadeOut(tween(180, easing = FastOutLinearInEasing))
                                }
                            }
                        ) {
                            composable(Routes.HOME) {
                                HomeScreen(
                                    vm = homeVm,
                                    onOpenNodes = { switchTab(Routes.NODES) },
                                    onOpenLogs = { navController.navigate(Routes.LOGS) },
                                    onOpenTest = { navController.navigate(Routes.TEST) },
                                    onOpenConnections = { navController.navigate(Routes.CONNECTIONS) }
                                )
                            }
                            composable(Routes.NODES) {
                                NodesScreen(vm = nodesVm)
                            }
                            composable(Routes.SUBS) {
                                SubsScreen(vm = subsVm, onAddClick = { showAdd = true })
                            }
                            composable(Routes.SETTINGS) {
                                SettingsScreen(
                                    vm = settingsVm,
                                    onOpenGroup = { group -> navController.navigate(Routes.settingsGroup(group)) }
                                )
                            }
                            composable(
                                route = Routes.SETTINGS_GROUP,
                                enterTransition = { slideInHorizontally(subEnterSpring) { (it * 0.24f).toInt() } + fadeIn(tween(220, easing = FastOutSlowInEasing)) },
                                exitTransition = { slideOutHorizontally(subEnterSpring) { -(it * 0.08f).toInt() } + fadeOut(tween(160)) },
                                popEnterTransition = { slideInHorizontally(subEnterSpring) { -(it * 0.12f).toInt() } + fadeIn(tween(220)) },
                                popExitTransition = { slideOutHorizontally(subEnterSpring) { (it * 0.25f).toInt() } + fadeOut(tween(180)) }
                            ) { entry ->
                                com.mihomo.tproxy.ui.SettingsCategoryScreen(
                                    group = entry.arguments?.getString("group").orEmpty(),
                                    vm = settingsVm,
                                    onBack = { navController.popBackStack() },
                                    onOpenApps = { navController.navigate(Routes.APPS) },
                                    onOpenLogs = { navController.navigate(Routes.LOGS) },
                                    onOpenConnections = { navController.navigate(Routes.CONNECTIONS) },
                                    onOpenDiagnostics = { navController.navigate(Routes.DIAGNOSTICS) },
                                    onOpenRules = { navController.navigate(Routes.RULES) }
                                )
                            }
                            composable(
                                route = Routes.CONNECTIONS,
                                enterTransition = { slideInHorizontally(subEnterSpring) { (it * 0.24f).toInt() } + fadeIn(tween(220, easing = FastOutSlowInEasing)) },
                                exitTransition = { slideOutHorizontally(subEnterSpring) { -(it * 0.08f).toInt() } + fadeOut(tween(160)) },
                                popEnterTransition = { slideInHorizontally(subEnterSpring) { -(it * 0.12f).toInt() } + fadeIn(tween(220)) },
                                popExitTransition = { slideOutHorizontally(subEnterSpring) { (it * 0.25f).toInt() } + fadeOut(tween(180)) }
                            ) {
                                ConnectionsScreen(vm = connectionsVm, onBack = { navController.popBackStack() }, onOpenRules = { navController.navigate(Routes.RULES) })
                            }
                            composable(
                                route = Routes.LOGS,
                                enterTransition = { slideInHorizontally(subEnterSpring) { (it * 0.24f).toInt() } + fadeIn(tween(220, easing = FastOutSlowInEasing)) },
                                exitTransition = { slideOutHorizontally(subEnterSpring) { -(it * 0.08f).toInt() } + fadeOut(tween(160)) },
                                popEnterTransition = { slideInHorizontally(subEnterSpring) { -(it * 0.12f).toInt() } + fadeIn(tween(220)) },
                                popExitTransition = { slideOutHorizontally(subEnterSpring) { (it * 0.25f).toInt() } + fadeOut(tween(180)) }
                            ) {
                                LogsScreen(vm = logsVm, onBack = { navController.popBackStack() })
                            }
                            composable(
                                route = Routes.APPS,
                                enterTransition = { slideInHorizontally(subEnterSpring) { (it * 0.24f).toInt() } + fadeIn(tween(220, easing = FastOutSlowInEasing)) },
                                exitTransition = { slideOutHorizontally(subEnterSpring) { -(it * 0.08f).toInt() } + fadeOut(tween(160)) },
                                popEnterTransition = { slideInHorizontally(subEnterSpring) { -(it * 0.12f).toInt() } + fadeIn(tween(220)) },
                                popExitTransition = { slideOutHorizontally(subEnterSpring) { (it * 0.25f).toInt() } + fadeOut(tween(180)) }
                            ) {
                                AppsScreen(vm = settingsVm, onBack = { navController.popBackStack() })
                            }
                            composable(
                                route = Routes.RULES,
                                enterTransition = { slideInHorizontally(subEnterSpring) { (it * 0.24f).toInt() } + fadeIn(tween(220, easing = FastOutSlowInEasing)) },
                                exitTransition = { slideOutHorizontally(subEnterSpring) { -(it * 0.08f).toInt() } + fadeOut(tween(160)) },
                                popEnterTransition = { slideInHorizontally(subEnterSpring) { -(it * 0.12f).toInt() } + fadeIn(tween(220)) },
                                popExitTransition = { slideOutHorizontally(subEnterSpring) { (it * 0.25f).toInt() } + fadeOut(tween(180)) }
                            ) {
                                RulesScreen(vm = rulesVm, onBack = { navController.popBackStack() })
                            }
                            composable(
                                route = Routes.DIAGNOSTICS,
                                enterTransition = { slideInHorizontally(subEnterSpring) { (it * 0.24f).toInt() } + fadeIn(tween(220, easing = FastOutSlowInEasing)) },
                                exitTransition = { slideOutHorizontally(subEnterSpring) { -(it * 0.08f).toInt() } + fadeOut(tween(160)) },
                                popEnterTransition = { slideInHorizontally(subEnterSpring) { -(it * 0.12f).toInt() } + fadeIn(tween(220)) },
                                popExitTransition = { slideOutHorizontally(subEnterSpring) { (it * 0.25f).toInt() } + fadeOut(tween(180)) }
                            ) {
                                DiagnosticsScreen(vm = settingsVm, onBack = { navController.popBackStack() })
                            }
                            composable(
                                route = Routes.TEST,
                                enterTransition = { slideInHorizontally(subEnterSpring) { (it * 0.24f).toInt() } + fadeIn(tween(220, easing = FastOutSlowInEasing)) },
                                exitTransition = { slideOutHorizontally(subEnterSpring) { -(it * 0.08f).toInt() } + fadeOut(tween(160)) },
                                popEnterTransition = { slideInHorizontally(subEnterSpring) { -(it * 0.12f).toInt() } + fadeIn(tween(220)) },
                                popExitTransition = { slideOutHorizontally(subEnterSpring) { (it * 0.25f).toInt() } + fadeOut(tween(180)) }
                            ) {
                                TestScreen(vm = testVm, onBack = { navController.popBackStack() })
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = showBottomBar,
                        enter = slideInVertically(subEnterSpring) { it } + fadeIn(tween(200)),
                        exit = slideOutVertically(subEnterSpring) { it } + fadeOut(tween(150))
                    ) {
                        ExpressiveNavBar(activeTab) { idx -> switchTab(Routes.topLevel[idx]) }
                    }
                }

                if (coreState.installing != null) {
                    InstallingOverlay(coreState.installing!!)
                }

                TopToastPill(
                    message = toastMessage,
                    onDismiss = { toastMessage = null },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(top = 8.dp, start = 20.dp, end = 20.dp)
                )

                if (showAdd) {
                    AddProfileDialog(
                        vm = subsVm,
                        initialText = pendingProfileUrl.value,
                        onDismiss = {
                            showAdd = false
                            onPendingProfileConsumed()
                        }
                    )
                }
            }
        }
    }
}

private data class NavTabSpec(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

/**
 * Floating Material 3 Expressive Navigation Pill:
 * Detached tonal capsule (`surfaceContainerHigh`) with spring-gliding `secondaryContainer` pill indicator.
 */
@Composable
fun ExpressiveNavBar(tab: Int, onSelect: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val tabs = remember {
        listOf(
            NavTabSpec("首页", Icons.Rounded.Home, Icons.Outlined.Home),
            NavTabSpec("节点", Icons.Rounded.Dns, Icons.Outlined.Dns),
            NavTabSpec("订阅", Icons.Rounded.CloudDownload, Icons.Outlined.CloudDownload),
            NavTabSpec("设置", Icons.Rounded.Settings, Icons.Outlined.Settings)
        )
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp),
            shape = CircleShape,
            color = cs.surfaceContainerHigh,
            tonalElevation = 3.dp,
            shadowElevation = 6.dp
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 6.dp)
            ) {
                val slot = maxWidth / tabs.size
                val pillX by animateDpAsState(
                    targetValue = slot * tab,
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
                    label = "navPillX"
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .offset(x = pillX)
                        .width(slot)
                        .height(50.dp)
                        .padding(horizontal = 4.dp)
                        .clip(CircleShape)
                        .background(cs.secondaryContainer)
                )
                val view = LocalView.current
                Row(Modifier.fillMaxSize()) {
                    tabs.forEachIndexed { idx, spec ->
                        val selected = idx == tab
                        val tint by animateColorAsState(
                            targetValue = if (selected) cs.onSecondaryContainer else cs.onSurfaceVariant,
                            animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                            label = "navTint$idx"
                        )
                        val iconScale by animateFloatAsState(
                            targetValue = if (selected) 1.10f else 1f,
                            animationSpec = spring(dampingRatio = 0.65f, stiffness = 480f),
                            label = "navScale$idx"
                        )
                        val iconLift by animateDpAsState(
                            targetValue = if (selected) (-1).dp else 0.dp,
                            animationSpec = spring(dampingRatio = 0.72f, stiffness = 480f),
                            label = "navLift$idx"
                        )
                        val interaction = remember { MutableInteractionSource() }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .expressivePressScale(interaction, pressedScale = 0.92f)
                                .clip(CircleShape)
                                .clickable(
                                    interactionSource = interaction,
                                    indication = ripple(bounded = true, color = cs.onSecondaryContainer)
                                ) {
                                    if (!selected) {
                                        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                        onSelect(idx)
                                    }
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = if (selected) spec.selectedIcon else spec.unselectedIcon,
                                contentDescription = spec.label,
                                tint = tint,
                                modifier = Modifier
                                    .offset(y = iconLift)
                                    .size(22.dp)
                                    .graphicsLayer {
                                        scaleX = iconScale
                                        scaleY = iconScale
                                    }
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = spec.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = tint
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun InstallingOverlay(text: String) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.56f)),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.width(264.dp),
            shape = RoundedCornerShape(28.dp),
            color = cs.surfaceContainerHigh,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ExpressiveLoadingIndicator(modifier = Modifier.size(40.dp), color = cs.primary)
                Spacer(Modifier.height(16.dp))
                Text("正在初始化内核", style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
                Spacer(Modifier.height(4.dp))
                Text(text, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        }
    }
}

private fun isErrorToast(message: String): Boolean =
    message.contains("失败") ||
        message.contains("未通过") ||
        message.contains("未获得") ||
        message.contains("未生效") ||
        message.contains("异常") ||
        message.contains("无效") ||
        message.contains("不可用") ||
        message.contains("无法") ||
        message.contains("未响应")

@Composable
private fun TopToastPill(
    message: String?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    var rendered by remember { mutableStateOf("") }
    if (!message.isNullOrBlank()) rendered = message
    val isError = isErrorToast(rendered)
    val bg = if (isError) cs.errorContainer else cs.surfaceContainerHigh
    val fg = if (isError) cs.onErrorContainer else cs.onSurface
    val dot = if (isError) cs.error else cs.primary
    val border = if (isError) cs.error.copy(alpha = 0.24f) else cs.outlineVariant.copy(alpha = 0.48f)

    AnimatedVisibility(
        visible = !message.isNullOrBlank(),
        modifier = modifier,
        enter = slideInVertically(
            animationSpec = spring(dampingRatio = 0.84f, stiffness = 520f),
            initialOffsetY = { -it }
        ) + fadeIn(tween(180)),
        exit = slideOutVertically(
            animationSpec = tween(160, easing = FastOutLinearInEasing),
            targetOffsetY = { -it / 2 }
        ) + fadeOut(tween(140))
    ) {
        Surface(
            shape = CircleShape,
            color = bg,
            contentColor = fg,
            tonalElevation = 4.dp,
            shadowElevation = 6.dp,
            border = BorderStroke(1.dp, border),
            modifier = Modifier
                .widthIn(max = 320.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(dot)
                )
                Text(
                    text = rendered,
                    style = MaterialTheme.typography.bodySmall,
                    color = fg,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
