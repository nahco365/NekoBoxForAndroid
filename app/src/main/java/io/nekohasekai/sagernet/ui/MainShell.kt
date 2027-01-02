package io.nekohasekai.sagernet.ui

import android.content.Intent

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.fragment.compose.AndroidFragment
import androidx.navigation.compose.*
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.isPlay
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.launchCustomTab
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

internal enum class MainPage(val route: String, val title: Int, val icon: Int, val link: String? = null) {
    Profiles("nav_configuration", R.string.menu_configuration, R.drawable.ic_action_description),
    Groups("nav_group", R.string.menu_group, R.drawable.ic_baseline_view_list_24),
    Rules("nav_route", R.string.menu_route, R.drawable.ic_maps_directions),
    Apps("nav_apps", R.string.proxied_apps, R.drawable.ic_navigation_apps),
    Automation("nav_automation", R.string.scene_title, R.drawable.ic_baseline_location_on_24),
    Settings("nav_settings", R.string.settings, R.drawable.ic_action_settings),
    Logs("nav_logcat", R.string.menu_log, R.drawable.ic_baseline_bug_report_24),
    Dashboard("nav_traffic", R.string.menu_dashboard, R.drawable.ic_baseline_transform_24),
    Tools("nav_tools", R.string.menu_tools, R.drawable.baseline_construction_24),
    Promotion("nav_tuiguang", R.string.ads, R.drawable.ic_social_share, "https://neko-box.pages.dev/\u55b5"),
    Docs("nav_faq", R.string.document, R.drawable.ic_device_data_usage, "https://matsuridayo.github.io/"),
    About("nav_about", R.string.menu_about, R.drawable.ic_baseline_info_24)
}

internal class MainNavigation {
    var showDashboard by mutableStateOf(false)
    var showControls by mutableStateOf(false)
    var compactScrolled by mutableStateOf(false)
    var drawerVisible = false

    // Import intents can arrive before the first composition installs the graph.
    val commands = Channel<suspend Navigator.() -> Unit>(Channel.UNLIMITED)
    fun go(page: MainPage) { commands.trySend { navigate(page) } }
    fun open() { commands.trySend { openDrawer() } }
    fun close() { commands.trySend { closeDrawer() } }

    class Navigator(
        val navigate: (MainPage) -> Unit,
        val openDrawer: () -> Unit,
        val closeDrawer: () -> Unit
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun MainActivity.MainShell(
    navigation: MainNavigation,
    controls: ConnectionState,
    toggle: () -> Unit,
    test: () -> Unit,
    panelHeight: (Int) -> Unit,
    background: () -> Unit
) {
    val context = LocalContext.current
    val controller = rememberNavController()
    val entry by controller.currentBackStackEntryAsState()
    val home = MainPage.Profiles.route
    val route = entry?.destination?.route ?: home
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val visible = drawer.isOpen || drawer.targetValue == DrawerValue.Open
    val selectedFocus = remember { FocusRequester() }
    val colors = MaterialTheme.colorScheme
    val compact = route == home && DataStore.activeCompactMode
    val statusColor = when {
        !compact -> colors.primary
        navigation.compactScrolled -> colors.surface
        else -> colors.surfaceContainerLow
    }
    val showDock = route == home || (navigation.showControls && !DataStore.activeCompactMode)
    val navigationColor = when {
        showDock && controls.service.connected && controls.expanded -> colors.primary
        route == home -> colors.surfaceContainerLow
        else -> colors.surface
    }
    SideEffect {
        systemBars.update(statusColor.toArgb(), navigationColor.toArgb())
        navigation.drawerVisible = visible
        controls.visible = route == home || navigation.showControls
    }
    LaunchedEffect(route) { controls.expanded = true }
    LaunchedEffect(drawer.isOpen) {
        if (drawer.isOpen) selectedFocus.requestFocus()
    }

    val navigator = remember(controller, drawer, context) {
        MainNavigation.Navigator(
            navigate = { page ->
                scope.launch { drawer.close() }
                when {
                    page == MainPage.Apps -> context.startActivity(Intent(context, AppManagerActivity::class.java))
                    page == MainPage.Automation -> context.startActivity(Intent(context, AutomationActivity::class.java))
                    page.link != null -> context.launchCustomTab(page.link)
                    controller.currentDestination?.route == page.route -> Unit
                    page.route == home -> controller.popBackStack(home, false)
                    else -> controller.navigate(page.route) {
                        popUpTo(home) { inclusive = false }
                        launchSingleTop = true
                    }
                }
            },
            openDrawer = { scope.launch { drawer.open() } },
            closeDrawer = { scope.launch { drawer.close() } }
        )
    }
    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = !DataStore.activeCompactMode,
        modifier = Modifier.fillMaxSize().semantics { testTagsAsResourceId = true },
        drawerContent = {
            ModalDrawerSheet(Modifier.widthIn(max = 320.dp)) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                    MainPage.entries.forEach { page ->
                        if (page == MainPage.Logs || page == MainPage.Promotion) {
                            HorizontalDivider(Modifier.padding(horizontal = 18.dp, vertical = 8.dp))
                        }
                        if (page == MainPage.Dashboard && !navigation.showDashboard) return@forEach
                        if (page == MainPage.Promotion && isPlay) return@forEach
                        val selected = page.route == route
                        NavigationDrawerItem(
                            label = { Text(stringResource(page.title)) },
                            icon = { Icon(painterResource(page.icon), null) },
                            selected = selected,
                            colors = NavigationDrawerItemDefaults.colors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer
                            ),
                            modifier = Modifier.padding(horizontal = 12.dp)
                                .testTag(context.packageName + ":id/" + page.route)
                                .then(if (selected) Modifier.focusRequester(selectedFocus) else Modifier),
                            onClick = { navigator.navigate(page) }
                        )
                    }
                }
            }
        }
    ) {
        Box(Modifier.fillMaxSize()) {
            NavHost(
                controller, startDestination = home, modifier = Modifier.fillMaxSize(),
                enterTransition = { fadeIn(tween(160)) + slideInHorizontally(tween(180)) { it / 12 } },
                exitTransition = { fadeOut(tween(130)) },
                popEnterTransition = { fadeIn(tween(160)) + slideInHorizontally(tween(180)) { -it / 12 } },
                popExitTransition = { fadeOut(tween(130)) }
            ) {
                composable(home) { AndroidFragment<ConfigurationFragment>() }
                composable(MainPage.Groups.route) { AndroidFragment<GroupFragment>() }
                composable(MainPage.Rules.route) { AndroidFragment<RouteFragment>() }
                composable(MainPage.Settings.route) {
                    MainPageLayout(MainPage.Settings, navigation) { SettingsRoute(this@MainShell) }
                }
                composable(MainPage.Tools.route) { AndroidFragment<ToolsFragment>() }
                composable(MainPage.Logs.route) { LogRoute(this@MainShell, navigation) }
                composable(MainPage.Dashboard.route) { AndroidFragment<WebviewFragment>() }
                composable(MainPage.About.route) {
                    MainPageLayout(MainPage.About, navigation) { AboutRoute() }
                }
            }
            if (!DataStore.activeCompactMode) {
                Box(Modifier.align(Alignment.BottomCenter).onSizeChanged { panelHeight(it.height) }) {
                    ConnectionControls(controls, toggle, test)
                }
            }
        }
    }
    LaunchedEffect(navigator) {
        for (command in navigation.commands) command(navigator)
    }
    BackHandler(visible || route == home) {
        if (visible) navigator.closeDrawer() else background()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MainPageLayout(
    page: MainPage,
    navigation: MainNavigation,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable () -> Unit
) {
    val prefix = LocalContext.current.packageName + ":id/"
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(page.title)) },
            modifier = Modifier.testTag(prefix + "toolbar"),
            windowInsets = WindowInsets(0),
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.primary,
                navigationIconContentColor = MaterialTheme.colorScheme.onPrimary,
                titleContentColor = MaterialTheme.colorScheme.onPrimary,
                actionIconContentColor = MaterialTheme.colorScheme.onPrimary
            ),
            navigationIcon = {
                IconButton(onClick = navigation::open, modifier = Modifier.testTag(prefix + "open_drawer")) {
                    Icon(painterResource(R.drawable.ic_navigation_menu),
                        stringResource(androidx.appcompat.R.string.abc_action_bar_home_description))
                }
            },
            actions = actions
        )
        Surface(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}
