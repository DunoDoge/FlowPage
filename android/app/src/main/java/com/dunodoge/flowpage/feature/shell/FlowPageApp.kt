package com.dunodoge.flowpage.feature.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.LocalSettings
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import com.dunodoge.flowpage.feature.collection.CollectionRoute
import com.dunodoge.flowpage.feature.data.DataControlRoute
import com.dunodoge.flowpage.feature.intake.IntakeLaunch
import com.dunodoge.flowpage.feature.intake.IntakeRoute
import com.dunodoge.flowpage.feature.transfer.ImportLaunch
import com.dunodoge.flowpage.feature.transfer.ShareSheetHost

import com.dunodoge.flowpage.feature.reader.ReaderRoute
import com.dunodoge.flowpage.feature.settings.SettingsRoute
import com.dunodoge.flowpage.feature.sync.SyncRoute
import com.dunodoge.flowpage.feature.tags.TagsRoute

object Routes {
    const val COLLECTION = "collection"
    const val TAGS = "tags"
    const val SYNC = "sync"
    const val SETTINGS = "settings"
    const val INTAKE = "intake"

    /** Data-control sub-page (task 11.7): cache clean + full local-data wipe, reached from Settings. */
    const val DATA_CONTROL = "data_control"


    /** Reader destination pattern; use [reader] to build a concrete route for one bookmark. */
    const val READER = "reader/{bookmarkId}"

    fun reader(bookmarkId: BookmarkId): String = "reader/${bookmarkId.value}"
}

private data class TopLevelDestination(val route: String, val label: String)

private val topLevelDestinations = listOf(
    TopLevelDestination(Routes.COLLECTION, "笺流"),
    TopLevelDestination(Routes.TAGS, "标签"),
    TopLevelDestination(Routes.SYNC, "同步"),
    TopLevelDestination(Routes.SETTINGS, "设置"),
)

/**
 * Single-activity Compose shell hosting the four top-level destinations (design D04 / product IA) and
 * the unified intake preview.
 *
 * The 笺流 destination owns the library sidebar internally (docked rail on wide screens, modal drawer on
 * narrow ones); the 标签 destination carries tag management. The separate organizer page has been retired —
 * its folder tree and tag sections moved into the sidebar and the 标签 page, and its recycle-bin deletion
 * groups are reachable from the 回收站 smart view.
 *
 * A system entry ([initialLaunch] from ACTION_SEND / ACTION_VIEW, task 4.8) starts directly on and
 * navigates to [Routes.INTAKE], which runs the same [com.dunodoge.flowpage.feature.intake.IntakeViewModel]
 * pipeline a manual input uses; nothing is written until the user confirms. A repeated delivery (new
 * token) re-triggers the preview even while the intake route is already on screen.
 *
 * The floating bottom tab bar selects exactly one destination at a time. Switching uses
 * `saveState`/`restoreState` so each destination keeps its ViewModel (query + scroll). Navigation Compose
 * owns the history; no root-level back handler is registered.
 */
@Composable
fun FlowPageApp(
    dependencies: FeatureDependencies,
    initialLaunch: IntakeLaunch? = null,
    initialImport: ImportLaunch? = null,
) {
    val settings by dependencies.settingsRepository.settings.collectAsState(initial = LocalSettings())
    val darkTheme = settings.display.darkTheme ?: isSystemInDarkTheme()
    FlowPageTheme(darkTheme = darkTheme) {
        val navController = rememberNavController()
        val backStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = backStackEntry?.destination?.route
        val startDestination = when {
            initialImport != null -> Routes.SETTINGS
            initialLaunch != null -> Routes.INTAKE
            else -> Routes.COLLECTION
        }

        // One-shot launch: a system entry seeds exactly one intake preview and is then consumed, so a
        // later manual "收笺" opens an empty editor instead of replaying the last shared link.
        var pendingLaunch by remember { mutableStateOf(initialLaunch) }
        var pendingImport by remember { mutableStateOf(initialImport) }
        var shareIds by remember { mutableStateOf<Set<BookmarkId>?>(null) }
        var shareToken by remember { mutableIntStateOf(0) }

        LaunchedEffect(initialLaunch?.token) {
            if (initialLaunch != null) {
                pendingLaunch = initialLaunch
                if (currentRoute != Routes.INTAKE) {
                    navController.navigate(Routes.INTAKE)
                }
            }
        }

        // A delivered file (ACTION_VIEW/ACTION_SEND) switches to the Settings pane and opens the import
        // sheet there (Settings context); consumed so a later in-app import opens an empty picker.
        LaunchedEffect(initialImport?.token) {
            if (initialImport != null) {
                pendingImport = initialImport
                if (currentRoute != Routes.SETTINGS) {
                    navController.navigateTopLevel(Routes.SETTINGS)
                }
            }
        }

        fun closeIntake() {
            if (!navController.popBackStack()) {
                navController.navigate(Routes.COLLECTION) { launchSingleTop = true }
            }
        }


        // The reader is a full-screen destination: it hides the floating tab bar so the article is the
        // only thing on screen (back returns to the collection that opened it).
        val readerEntry: ((BookmarkId) -> Unit)? =
            if (dependencies.readerRepository != null && dependencies.articleFetch != null) {
                { bookmarkId -> navController.navigate(Routes.reader(bookmarkId)) }
            } else {
                null
            }

        shareIds?.let { ids ->
            ShareSheetHost(
                dependencies = dependencies,
                bookmarkIds = ids,
                sessionKey = shareToken,
                onDismiss = { shareIds = null },
            )
        }

        Scaffold(
            containerColor = AppTheme.colors.surface,
            bottomBar = {
                if (currentRoute != Routes.INTAKE && currentRoute != Routes.READER) {
                    AppFloatingTabBar(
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
                        onOpenReader = readerEntry,
                        onShareBookmark = { id -> shareIds = setOf(id); shareToken += 1 },
                        onShareSelected = { ids -> shareIds = ids; shareToken += 1 },
                    )
                }
                composable(Routes.TAGS) {
                    TagsRoute(dependencies)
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
                    SettingsRoute(
                        dependencies = dependencies,
                        initialImport = pendingImport,
                        onImportConsumed = { pendingImport = null },
                        onOpenDataControl = { navController.navigate(Routes.DATA_CONTROL) },
                    )
                }
                composable(Routes.DATA_CONTROL) {
                    DataControlRoute(
                        dependencies = dependencies,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(
                    route = Routes.READER,
                    arguments = listOf(navArgument("bookmarkId") { type = NavType.StringType }),
                ) { entry ->
                    val bookmarkId = entry.arguments?.getString("bookmarkId")?.takeIf { it.isNotBlank() }
                    if (bookmarkId != null) {
                        ReaderRoute(
                            dependencies = dependencies,
                            bookmarkId = BookmarkId(bookmarkId),
                            onBack = { navController.popBackStack() },
                            onShare = { id -> shareIds = setOf(id); shareToken += 1 },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Floating rounded tab bar (product IA): a padded pill that hovers above the content rather than a
 * full-bleed flush bar. The selected destination gets a raised surface highlight and the action-primary
 * label; the rest stay secondary.
 */
@Composable
private fun AppFloatingTabBar(
    currentRoute: String?,
    onSelect: (String) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = AppTheme.colors.surfaceAlt,
            shadowElevation = 8.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                topLevelDestinations.forEach { destination ->
                    val selected = currentRoute == destination.route
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(if (selected) AppTheme.colors.surface else Color.Transparent)
                            .selectable(
                                selected = selected,
                                role = Role.Tab,
                                onClick = { onSelect(destination.route) },
                            )
                            .testTag("nav.${destination.route}"),
                        contentAlignment = Alignment.Center,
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
    }
}

private fun NavHostController.navigateTopLevel(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
