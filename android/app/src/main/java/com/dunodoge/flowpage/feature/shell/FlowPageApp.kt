package com.dunodoge.flowpage.feature.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.LocalSettings
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import com.dunodoge.flowpage.feature.collection.CollectionRoute
import com.dunodoge.flowpage.feature.collection.OrganizerRoute
import com.dunodoge.flowpage.feature.intake.IntakeLaunch
import com.dunodoge.flowpage.feature.intake.IntakeRoute
import com.dunodoge.flowpage.feature.settings.SettingsRoute
import com.dunodoge.flowpage.feature.sync.SyncRoute

object Routes {
    const val COLLECTION = "collection"
    const val ORGANIZER = "organizer"
    const val SYNC = "sync"
    const val SETTINGS = "settings"
    const val INTAKE = "intake"
}

private data class TopLevelDestination(val route: String, val label: String)

private val topLevelDestinations = listOf(
    TopLevelDestination(Routes.COLLECTION, "收藏"),
    TopLevelDestination(Routes.SYNC, "同步"),
    TopLevelDestination(Routes.SETTINGS, "设置"),
)

/**
 * Single-activity Compose shell hosting the three top-level destinations (design D04 / task 5.2) and
 * the unified intake preview.
 *
 * A system entry ([initialLaunch] from ACTION_SEND / ACTION_VIEW, task 4.8) starts directly on and
 * navigates to [Routes.INTAKE], which runs the same [com.dunodoge.flowpage.feature.intake.IntakeViewModel]
 * pipeline a manual input uses; nothing is written until the user confirms. A repeated delivery (new
 * token) re-triggers the preview even while the intake route is already on screen.
 *
 * The bottom bar selects exactly one destination at a time. Switching uses `saveState`/`restoreState`
 * so each destination keeps its ViewModel (query + scroll). Navigation Compose owns the history; no
 * root-level back handler is registered.
 */
@Composable
fun FlowPageApp(
    dependencies: FeatureDependencies,
    initialLaunch: IntakeLaunch? = null,
) {
    val settings by dependencies.settingsRepository.settings.collectAsState(initial = LocalSettings())
    val darkTheme = settings.display.darkTheme ?: isSystemInDarkTheme()
    FlowPageTheme(darkTheme = darkTheme) {
        val navController = rememberNavController()
        val backStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = backStackEntry?.destination?.route
        val startDestination = if (initialLaunch != null) Routes.INTAKE else Routes.COLLECTION

        // One-shot launch: a system entry seeds exactly one intake preview and is then consumed, so a
        // later manual "收下链接" opens an empty editor instead of replaying the last shared link.
        var pendingLaunch by remember { mutableStateOf(initialLaunch) }
        // Folder chosen in the Organizer; consumed by the collection route to apply the filter.
        var pendingCollectionFolder by remember { mutableStateOf<FolderId?>(null) }

        LaunchedEffect(initialLaunch?.token) {
            if (initialLaunch != null) {
                pendingLaunch = initialLaunch
                if (currentRoute != Routes.INTAKE) {
                    navController.navigate(Routes.INTAKE)
                }
            }
        }

        fun closeIntake() {
            if (!navController.popBackStack()) {
                navController.navigate(Routes.COLLECTION) { launchSingleTop = true }
            }
        }

        Scaffold(
            containerColor = AppTheme.colors.surface,
            bottomBar = {
                if (currentRoute != Routes.INTAKE && currentRoute != Routes.ORGANIZER) {
                    AppBottomNavigationBar(
                        currentRoute = currentRoute,
                        onSelect = { route -> navController.navigateTopLevel(route) },
                    )
                }
            },
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = startDestination,
                modifier = Modifier.padding(innerPadding),
            ) {
                composable(Routes.COLLECTION) {
                    CollectionRoute(
                        dependencies = dependencies,
                        onOpenIntake = {
                            pendingLaunch = null
                            navController.navigate(Routes.INTAKE)
                        },
                        onOpenOrganizer = if (dependencies.organizerRepository != null) {
                            { navController.navigate(Routes.ORGANIZER) }
                        } else {
                            null
                        },
                        pendingFolderFilter = pendingCollectionFolder,
                        onFolderFilterConsumed = { pendingCollectionFolder = null },
                    )
                }
                composable(Routes.ORGANIZER) {
                    OrganizerRoute(
                        dependencies = dependencies,
                        onOpenFolder = { folderId ->
                            pendingCollectionFolder = folderId
                            navController.popBackStack(Routes.COLLECTION, inclusive = false)
                        },
                        onBack = {
                            if (!navController.popBackStack()) {
                                navController.navigate(Routes.COLLECTION) { launchSingleTop = true }
                            }
                        },
                    )
                }
                composable(Routes.INTAKE) {
                    IntakeRoute(
                        dependencies = dependencies,
                        onClose = { closeIntake() },
                        initialLaunch = pendingLaunch,
                    )
                }
                composable(Routes.SYNC) {
                    SyncRoute(dependencies)
                }
                composable(Routes.SETTINGS) {
                    SettingsRoute(dependencies)
                }
            }
        }
    }
}

@Composable
private fun AppBottomNavigationBar(
    currentRoute: String?,
    onSelect: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppTheme.colors.surfaceAlt)
            .navigationBarsPadding()
            .heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        topLevelDestinations.forEach { destination ->
            val selected = currentRoute == destination.route
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .selectable(
                        selected = selected,
                        role = Role.Tab,
                        onClick = { onSelect(destination.route) },
                    )
                    .padding(vertical = AppTheme.spacing.md),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = destination.label,
                    style = AppTheme.typography.labelLarge,
                    color = if (selected) AppTheme.colors.actionPrimary else AppTheme.colors.contentSecondary,
                )
            }
        }
    }
}

private fun NavHostController.navigateTopLevel(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}