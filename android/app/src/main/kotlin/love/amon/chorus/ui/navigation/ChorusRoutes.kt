package love.amon.chorus.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSerializable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.runtime.serialization.NavKeySerializer
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.Serializable

/**
 * Typed Navigation 3 routes for Chorus Android.
 *
 * Primary IA: Home / Search / Library (three independent saved back stacks).
 * Secondary entries: Account / MusicSources (surfaced only where real behavior exists).
 * Detail selection: TrackDetail(mediaId) — independent from active playback.
 */
@Serializable
sealed interface ChorusRoute : NavKey {
    @Serializable
    data object Home : ChorusRoute

    @Serializable
    data object Search : ChorusRoute

    @Serializable
    data object Library : ChorusRoute

    @Serializable
    data class TrackDetail(val mediaId: String) : ChorusRoute

    @Serializable
    data object Account : ChorusRoute

    @Serializable
    data object MusicSources : ChorusRoute
}

data class TopLevelDestination(
    val route: ChorusRoute,
    val id: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

val CHORUS_TOP_LEVEL_DESTINATIONS: List<TopLevelDestination> = listOf(
    TopLevelDestination(
        route = ChorusRoute.Home,
        id = "home",
        label = "Home",
        selectedIcon = Icons.Rounded.Home,
        unselectedIcon = Icons.Outlined.Home
    ),
    TopLevelDestination(
        route = ChorusRoute.Search,
        id = "search",
        label = "Search",
        selectedIcon = Icons.Rounded.Search,
        unselectedIcon = Icons.Outlined.Search
    ),
    TopLevelDestination(
        route = ChorusRoute.Library,
        id = "library",
        label = "Library",
        selectedIcon = Icons.Rounded.LibraryMusic,
        unselectedIcon = Icons.Outlined.LibraryMusic
    )
)

val CHORUS_TOP_LEVEL_ROUTES: Set<NavKey> = CHORUS_TOP_LEVEL_DESTINATIONS.map { it.route }.toSet()

fun topLevelRouteFromSectionId(sectionId: String): ChorusRoute =
    CHORUS_TOP_LEVEL_DESTINATIONS.firstOrNull { it.id == sectionId }?.route ?: ChorusRoute.Home

fun sectionIdForRoute(route: NavKey): String =
    CHORUS_TOP_LEVEL_DESTINATIONS.firstOrNull { it.route == route }?.id ?: "home"

/**
 * Remembers multi-backstack Navigation 3 state that survives configuration changes and process death.
 */
@Composable
fun rememberChorusNavigationState(
    startRoute: NavKey = ChorusRoute.Home,
    initialTopLevelRoute: NavKey = startRoute,
    topLevelRoutes: Set<NavKey> = CHORUS_TOP_LEVEL_ROUTES
): ChorusNavigationState {
    val topLevelRoute = rememberSerializable(stateSerializer = NavKeySerializer()) {
        mutableStateOf(
            if (initialTopLevelRoute in topLevelRoutes) initialTopLevelRoute else startRoute
        )
    }
    val backStacks = topLevelRoutes.associateWith { key -> rememberNavBackStack(key) }
    return remember(startRoute, topLevelRoutes) {
        ChorusNavigationState(
            startRoute = startRoute,
            topLevelRoute = topLevelRoute,
            backStacks = backStacks
        )
    }
}

/**
 * Navigation 3 multi-backstack state holder following the official AndroidX multiple-backstacks pattern.
 */
class ChorusNavigationState(
    val startRoute: NavKey,
    topLevelRoute: MutableState<NavKey>,
    val backStacks: Map<NavKey, NavBackStack<NavKey>>
) {
    var topLevelRoute: NavKey by topLevelRoute

    val currentBackStack: NavBackStack<NavKey>
        get() = backStacks[topLevelRoute] ?: backStacks.getValue(startRoute)

    val currentRoute: NavKey
        get() = currentBackStack.lastOrNull() ?: topLevelRoute

    val selectedTrackMediaId: String?
        get() = (currentBackStack.lastOrNull() as? ChorusRoute.TrackDetail)?.mediaId

    val canNavigateBack: Boolean
        get() = currentBackStack.size > 1 || topLevelRoute != startRoute

    @Composable
    fun toDecoratedEntries(entryProvider: (NavKey) -> NavEntry<NavKey>): List<NavEntry<NavKey>> {
        val decoratedEntries = backStacks.mapValues { (_, stack) ->
            val decorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator<NavKey>(),
                rememberViewModelStoreNavEntryDecorator<NavKey>()
            )
            rememberDecoratedNavEntries(
                backStack = stack,
                entryDecorators = decorators,
                entryProvider = entryProvider
            )
        }
        return getTopLevelRoutesInUse().flatMap { decoratedEntries[it] ?: emptyList() }
    }

    private fun getTopLevelRoutesInUse(): List<NavKey> = if (topLevelRoute == startRoute) {
        listOf(startRoute)
    } else {
        listOf(startRoute, topLevelRoute)
    }
}

/**
 * Coordinates forward navigation, tab switching, detail selection, back navigation,
 * and saved-state account re-verification on [ChorusNavigationState].
 */
class ChorusNavigator(val state: ChorusNavigationState) {
    private val _reselectEvents = MutableSharedFlow<NavKey>(extraBufferCapacity = 1)
    val reselectEvents = _reselectEvents.asSharedFlow()

    fun selectTopLevel(route: NavKey) {
        if (route !in state.backStacks.keys) return
        if (state.topLevelRoute == route) {
            _reselectEvents.tryEmit(route)
        } else {
            state.topLevelRoute = route
        }
    }

    fun openTrackDetail(mediaId: String) {
        val stack = state.currentBackStack
        val target = ChorusRoute.TrackDetail(mediaId)
        val top = stack.lastOrNull()
        if (top == target) return
        if (top is ChorusRoute.TrackDetail) {
            // Replace active detail selection in-place so list-detail stays shallow and crisp.
            stack[stack.lastIndex] = target
        } else {
            stack.add(target)
        }
    }

    fun openSecondary(route: ChorusRoute) {
        if (route in state.backStacks.keys) {
            selectTopLevel(route)
            return
        }
        val stack = state.currentBackStack
        if (stack.lastOrNull() != route) {
            stack.add(route)
        }
    }

    fun goBack(): Boolean {
        val stack = state.currentBackStack
        if (stack.size > 1) {
            stack.removeLastOrNull()
            return true
        }
        if (state.topLevelRoute != state.startRoute) {
            state.topLevelRoute = state.startRoute
            return true
        }
        return false
    }

    /**
     * Re-verifies restored or active navigation stacks after an account switch or sign-out.
     *
     * - Removes any [ChorusRoute.TrackDetail] whose mediaId is no longer in the authorized catalog
     *   or when switching away from a previous account session.
     * - Preserves top-level tab position so navigation context remains predictable.
     */
    fun reconcileAfterAccountTransition(validMediaIds: Set<String>, clearDetailSelections: Boolean) {
        state.backStacks.values.forEach { stack ->
            for (index in stack.lastIndex downTo 1) {
                val entry = stack[index]
                if (entry is ChorusRoute.TrackDetail &&
                    (clearDetailSelections || entry.mediaId !in validMediaIds)
                ) {
                    stack.removeAt(index)
                }
            }
        }
    }
}
