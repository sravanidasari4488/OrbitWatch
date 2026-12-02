package com.orbitwatch.app.ui.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Alignment
import androidx.compose.material3.CircularProgressIndicator
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.orbitwatch.app.data.local.SessionStore
import com.orbitwatch.app.ui.auth.AuthScreen
import com.orbitwatch.app.ui.passes.PassDetailScreen
import com.orbitwatch.app.ui.passes.PassesScreen
import com.orbitwatch.app.ui.passes.SkyViewScreen
import com.orbitwatch.app.ui.settings.SettingsScreen
import com.orbitwatch.app.ui.watchlist.WatchlistScreen
import com.orbitwatch.app.ui.weather.SpaceWeatherScreen
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

object Routes {
    const val AUTH = "auth"
    const val PASSES = "passes"
    const val WATCHLIST = "watchlist"
    const val WEATHER = "weather"
    const val SETTINGS = "settings"
    const val DETAIL = "pass/{id}"
    const val SKY = "sky/{id}"
    fun detail(id: String) = "pass/$id"
    fun sky(id: String) = "sky/$id"
}

@HiltViewModel
class AppViewModel @Inject constructor(session: SessionStore) : ViewModel() {
    /** null while the first value is loading. */
    val onboarded: StateFlow<Boolean?> = session.onboarded
        .map<Boolean, Boolean?> { it }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab(Routes.PASSES, "Passes", Icons.Default.Public),
    Tab(Routes.WATCHLIST, "Watchlist", Icons.Default.Star),
    Tab(Routes.WEATHER, "Space weather", Icons.Default.WbSunny),
    Tab(Routes.SETTINGS, "Settings", Icons.Default.Settings),
)

@Composable
fun AppNav(
    pendingPassId: String?,
    onPendingPassConsumed: () -> Unit,
    appVm: AppViewModel = hiltViewModel(),
) {
    val onboarded by appVm.onboarded.collectAsStateWithLifecycle()
    if (onboarded == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }

    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val currentDestination = backStack?.destination

    // Notification tap -> open that pass.
    LaunchedEffect(pendingPassId, onboarded) {
        if (pendingPassId != null && onboarded == true) {
            nav.navigate(Routes.detail(pendingPassId))
            onPendingPassConsumed()
        }
    }

    val showBar = tabs.any { tab -> currentDestination?.hierarchy?.any { it.route == tab.route } == true }

    Scaffold(
        bottomBar = {
            if (showBar) {
                NavigationBar {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = currentDestination?.hierarchy?.any { it.route == tab.route } == true,
                            onClick = {
                                nav.navigate(tab.route) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = if (onboarded == true) Routes.PASSES else Routes.AUTH,
            modifier = Modifier.padding(padding),
        ) {
            composable(Routes.AUTH) {
                AuthScreen(onDone = {
                    nav.navigate(Routes.PASSES) { popUpTo(Routes.AUTH) { inclusive = true } }
                })
            }
            composable(Routes.PASSES) { PassesScreen(onOpenPass = { nav.navigate(Routes.detail(it)) }) }
            composable(Routes.WATCHLIST) { WatchlistScreen(onSignIn = { nav.navigate(Routes.AUTH) }) }
            composable(Routes.WEATHER) { SpaceWeatherScreen() }
            composable(Routes.SETTINGS) { SettingsScreen(onSignIn = { nav.navigate(Routes.AUTH) }) }
            composable(Routes.DETAIL, arguments = listOf(navArgument("id") { type = NavType.StringType })) {
                PassDetailScreen(onBack = { nav.popBackStack() }, onOpenSky = { id -> nav.navigate(Routes.sky(id)) })
            }
            composable(Routes.SKY, arguments = listOf(navArgument("id") { type = NavType.StringType })) {
                SkyViewScreen(onBack = { nav.popBackStack() })
            }
        }
    }
}
