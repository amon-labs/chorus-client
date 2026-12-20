package love.amon.chorus.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.material3.adaptive.navigation3.ListDetailSceneStrategy
import androidx.compose.material3.adaptive.navigation3.rememberListDetailSceneStrategy
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import androidx.window.core.layout.WindowSizeClass
import kotlinx.coroutines.launch
import love.amon.chorus.data.DevicePreferences
import love.amon.chorus.media.LocalAudioFixtures
import love.amon.chorus.media.PlayableMediaItem
import love.amon.chorus.media.PlaybackCoordinator
import love.amon.chorus.media.PlaybackDiagnosticEvent
import love.amon.chorus.media.PlaybackSnapshot
import love.amon.chorus.runtime.AccountId
import love.amon.chorus.runtime.AccountSession
import love.amon.chorus.runtime.ApplicationRuntime
import love.amon.chorus.runtime.BuildInfo
import love.amon.chorus.ui.adaptive.ChorusFoldPosture
import love.amon.chorus.ui.adaptive.rememberChorusFoldPosture
import love.amon.chorus.ui.destinations.AccountScreen
import love.amon.chorus.ui.destinations.HomeScreen
import love.amon.chorus.ui.destinations.LibraryScreen
import love.amon.chorus.ui.destinations.MusicSourcesScreen
import love.amon.chorus.ui.destinations.PRIMARY_LOCAL_ACCOUNT
import love.amon.chorus.ui.destinations.SearchScreen
import love.amon.chorus.ui.destinations.TrackDetailPlaceholder
import love.amon.chorus.ui.destinations.TrackDetailScreen
import love.amon.chorus.ui.navigation.CHORUS_TOP_LEVEL_DESTINATIONS
import love.amon.chorus.ui.navigation.ChorusNavigator
import love.amon.chorus.ui.navigation.ChorusRoute
import love.amon.chorus.ui.navigation.rememberChorusNavigationState
import love.amon.chorus.ui.navigation.sectionIdForRoute
import love.amon.chorus.ui.navigation.topLevelRouteFromSectionId
import love.amon.chorus.ui.player.ChorusMiniPlayer
import love.amon.chorus.ui.player.ChorusNowPlayingOverlay
import love.amon.chorus.ui.theme.LocalChorusLayoutMetrics
import love.amon.chorus.ui.theme.LocalChorusReducedMotion

/**
 * Root stateful Chorus Android shell wired to [ApplicationRuntime], [DevicePreferences],
 * and [PlaybackCoordinator].
 */
@Composable
fun ChorusAppRoot(
    runtime: ApplicationRuntime,
    devicePreferences: DevicePreferences,
    playbackCoordinator: PlaybackCoordinator,
    modifier: Modifier = Modifier
) {
    val activeAccount by runtime.activeAccount.collectAsStateWithLifecycle()
    val isolatedFailures by runtime.isolatedFailures.collectAsStateWithLifecycle()
    val playbackState by playbackCoordinator.state.collectAsStateWithLifecycle()
    val offlineRetainedKeys by playbackCoordinator.offlineRetainedKeys.collectAsStateWithLifecycle()
    val diagnosticEvents by playbackCoordinator.diagnostics.events.collectAsStateWithLifecycle()
    val useDynamicColor by devicePreferences.useDynamicColor.collectAsStateWithLifecycle(
        initialValue = DevicePreferences.DEFAULT_USE_DYNAMIC_COLOR
    )
    val persistedSectionId by devicePreferences.selectedSection.collectAsStateWithLifecycle(
        initialValue = null
    )
    val sectionId = persistedSectionId ?: return
    val uiScope = rememberCoroutineScope()

    ChorusShellContent(
        activeAccount = activeAccount,
        buildInfo = runtime.buildInfo,
        fixtures = LocalAudioFixtures.all,
        playbackState = playbackState,
        offlineRetainedKeys = offlineRetainedKeys,
        isolatedFailureCount = isolatedFailures.size,
        diagnosticEvents = diagnosticEvents,
        useDynamicColor = useDynamicColor,
        initialSectionId = sectionId,
        onPersistTopLevelSection = { sectionId ->
            uiScope.launch { devicePreferences.setSelectedSection(sectionId) }
        },
        onSetDynamicColor = { enabled ->
            uiScope.launch { devicePreferences.setUseDynamicColor(enabled) }
        },
        onActivateAccount = { accountId ->
            uiScope.launch {
                runtime.activateAccount(accountId)
                playbackCoordinator.loadQueue(
                    items = LocalAudioFixtures.all,
                    startIndex = 0,
                    playWhenReady = false
                )
            }
        },
        onSignOut = {
            uiScope.launch { runtime.clearAccount() }
        },
        onPlayTrack = { item ->
            uiScope.launch {
                playbackCoordinator.selectOrLoadByMediaId(
                    mediaId = item.mediaId,
                    fallbackItems = LocalAudioFixtures.all,
                    autoPlay = true
                )
            }
        },
        onPlayTrackFromPosition = { item, positionMs ->
            uiScope.launch {
                val loaded = playbackCoordinator.selectOrLoadByMediaId(
                    mediaId = item.mediaId,
                    fallbackItems = LocalAudioFixtures.all,
                    autoPlay = true
                )
                if (loaded) {
                    playbackCoordinator.seekTo(positionMs)
                }
            }
        },
        onPlayPause = { uiScope.launch { playbackCoordinator.togglePlayPause() } },
        onPrevious = { uiScope.launch { playbackCoordinator.previous() } },
        onNext = { uiScope.launch { playbackCoordinator.next() } },
        onSeek = { targetMs -> uiScope.launch { playbackCoordinator.seekTo(targetMs) } },
        onSpeedChange = { speed -> uiScope.launch { playbackCoordinator.setPlaybackSpeed(speed) } },
        onToggleOffline = { item, currentlyRetained ->
            if (currentlyRetained) {
                playbackCoordinator.removeOfflineRetention(item)
            } else {
                playbackCoordinator.requestOfflineRetention(item)
            }
        },
        onRecoverError = { uiScope.launch { playbackCoordinator.recoverFromError() } },
        modifier = modifier
    )
}

/**
 * Pure presentation/navigation shell testable in both Robolectric host tests and Compose Previews.
 */
@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalMaterial3AdaptiveApi::class
)
@Composable
fun ChorusShellContent(
    activeAccount: AccountSession?,
    buildInfo: BuildInfo,
    fixtures: List<PlayableMediaItem>,
    playbackState: PlaybackSnapshot,
    offlineRetainedKeys: Set<String>,
    isolatedFailureCount: Int,
    diagnosticEvents: List<PlaybackDiagnosticEvent>,
    useDynamicColor: Boolean,
    initialSectionId: String = DevicePreferences.DEFAULT_SECTION,
    onPersistTopLevelSection: (String) -> Unit = {},
    onSetDynamicColor: (Boolean) -> Unit = {},
    onActivateAccount: (AccountId) -> Unit = {},
    onSignOut: () -> Unit = {},
    onPlayTrack: (PlayableMediaItem) -> Unit = {},
    onPlayTrackFromPosition: (PlayableMediaItem, Long) -> Unit = { _, _ -> },
    onPlayPause: () -> Unit = {},
    onPrevious: () -> Unit = {},
    onNext: () -> Unit = {},
    onSeek: (Long) -> Unit = {},
    onSpeedChange: (Float) -> Unit = {},
    onToggleOffline: (PlayableMediaItem, Boolean) -> Unit = { _, _ -> },
    onRecoverError: () -> Unit = {},
    windowAdaptiveInfoOverride: WindowAdaptiveInfo? = null,
    foldPostureOverride: ChorusFoldPosture? = null,
    initialNowPlayingExpanded: Boolean = false,
    previewAccountLabelOverride: String? = null,
    modifier: Modifier = Modifier
) {
    val windowAdaptiveInfo = windowAdaptiveInfoOverride ?: currentWindowAdaptiveInfoV2()
    val foldPosture = rememberChorusFoldPosture(override = foldPostureOverride)
    val isExpandedWidth = windowAdaptiveInfo.windowSizeClass.isWidthAtLeastBreakpoint(
        WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND
    )
    val isMediumOrExpanded = windowAdaptiveInfo.windowSizeClass.isWidthAtLeastBreakpoint(
        WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND
    )
    val layoutType = when {
        isExpandedWidth -> NavigationSuiteType.NavigationRail
        isMediumOrExpanded -> NavigationSuiteType.NavigationRail
        else -> NavigationSuiteType.NavigationBar
    }

    val navigationState = rememberChorusNavigationState(
        startRoute = ChorusRoute.Home,
        initialTopLevelRoute = topLevelRouteFromSectionId(initialSectionId)
    )
    val navigator = remember(navigationState) { ChorusNavigator(navigationState) }

    var isNowPlayingExpanded by rememberSaveable { mutableStateOf(initialNowPlayingExpanded) }
    var lastObservedSessionId by rememberSaveable { mutableStateOf(activeAccount?.sessionInstanceId) }

    val validMediaIds = remember(fixtures) { fixtures.map { it.mediaId }.toSet() }

    // Re-verify restored/active navigation state on account switch or sign-out.
    LaunchedEffect(activeAccount?.sessionInstanceId, validMediaIds) {
        val nextSessionId = activeAccount?.sessionInstanceId
        val accountSwitchedOrSignedOut = lastObservedSessionId != null && lastObservedSessionId != nextSessionId
        if (accountSwitchedOrSignedOut) {
            navigator.reconcileAfterAccountTransition(
                validMediaIds = validMediaIds,
                clearDetailSelections = true
            )
            if (nextSessionId == null) {
                isNowPlayingExpanded = false
            }
        } else {
            navigator.reconcileAfterAccountTransition(
                validMediaIds = validMediaIds,
                clearDetailSelections = false
            )
        }
        lastObservedSessionId = nextSessionId
    }

    // Collapse Now Playing automatically if playback queue becomes empty (e.g. sign-out).
    LaunchedEffect(playbackState.currentItem) {
        if (playbackState.currentItem == null && isNowPlayingExpanded) {
            isNowPlayingExpanded = false
        }
    }

    val homeListState = rememberLazyListState()
    val libraryListState = rememberLazyListState()
    LaunchedEffect(navigator.reselectEvents) {
        navigator.reselectEvents.collect { route ->
            when (route) {
                ChorusRoute.Home -> homeListState.animateScrollToItem(0)
                ChorusRoute.Library -> libraryListState.animateScrollToItem(0)
                else -> Unit
            }
        }
    }

    val paneDirective = remember(windowAdaptiveInfo, isExpandedWidth, foldPosture) {
        val base = calculatePaneScaffoldDirective(windowAdaptiveInfo)
        val allowTwoPanes = isExpandedWidth || foldPosture is ChorusFoldPosture.Book
        if (allowTwoPanes) base else base.copy(maxHorizontalPartitions = 1)
    }
    val listDetailStrategy = rememberListDetailSceneStrategy<NavKey>(directive = paneDirective)

    val metrics = LocalChorusLayoutMetrics.current
    val reducedMotion = LocalChorusReducedMotion.current
    val hasMiniPlayer = playbackState.currentItem != null
    val miniPlayerClearance = if (hasMiniPlayer) metrics.miniPlayerHeight + 24.dp else 0.dp
    val effectiveAccountLabel = activeAccount?.accountId?.rawValue ?: previewAccountLabelOverride
    val canPlay = effectiveAccountLabel != null

    val currentRoute = navigationState.currentRoute
    val showBackButton = when (currentRoute) {
        is ChorusRoute.Account,
        is ChorusRoute.MusicSources
        -> true

        is ChorusRoute.TrackDetail -> !isExpandedWidth

        else -> false
    }

    val topBarTitle = when (currentRoute) {
        ChorusRoute.Home -> "Chorus"
        ChorusRoute.Search -> "Search"
        ChorusRoute.Library -> "Library"
        is ChorusRoute.TrackDetail -> if (isExpandedWidth) "Library" else "Track Details"
        ChorusRoute.Account -> "Account"
        ChorusRoute.MusicSources -> "Music Sources"
        else -> "Chorus"
    }

    val entryProvider = entryProvider<NavKey> {
        entry<ChorusRoute.Home> {
            HomeScreen(
                activeAccountLabel = effectiveAccountLabel,
                fixtures = fixtures,
                playbackState = playbackState,
                offlineRetainedKeys = offlineRetainedKeys,
                bottomContentPadding = miniPlayerClearance,
                onActivateLocalAccount = { onActivateAccount(PRIMARY_LOCAL_ACCOUNT) },
                onOpenAccount = { navigator.openSecondary(ChorusRoute.Account) },
                onOpenMusicSources = { navigator.openSecondary(ChorusRoute.MusicSources) },
                onInspectTrack = { item -> navigator.openTrackDetail(item.mediaId) },
                onPlayTrack = onPlayTrack,
                listState = homeListState
            )
        }

        entry<ChorusRoute.Search> {
            SearchScreen(
                fixtures = fixtures,
                playbackState = playbackState,
                offlineRetainedKeys = offlineRetainedKeys,
                canPlay = canPlay,
                bottomContentPadding = miniPlayerClearance,
                onInspectTrack = { item -> navigator.openTrackDetail(item.mediaId) },
                onPlayTrack = onPlayTrack
            )
        }

        entry<ChorusRoute.Library>(
            metadata = ListDetailSceneStrategy.listPane(
                detailPlaceholder = { TrackDetailPlaceholder() }
            )
        ) {
            LibraryScreen(
                fixtures = fixtures,
                selectedMediaId = navigationState.selectedTrackMediaId,
                playbackState = playbackState,
                offlineRetainedKeys = offlineRetainedKeys,
                canPlay = canPlay,
                bottomContentPadding = miniPlayerClearance,
                onSelectTrack = { item -> navigator.openTrackDetail(item.mediaId) },
                onPlayTrack = onPlayTrack,
                listState = libraryListState
            )
        }

        entry<ChorusRoute.TrackDetail>(
            metadata = ListDetailSceneStrategy.detailPane()
        ) { detail ->
            val item = fixtures.firstOrNull { it.mediaId == detail.mediaId }
            TrackDetailScreen(
                item = item,
                playbackState = playbackState,
                isOfflineRetained = item?.let { it.identity.cacheKey in offlineRetainedKeys } == true,
                canPlay = canPlay,
                bottomContentPadding = miniPlayerClearance,
                onPlayTrack = onPlayTrack,
                onPlayFromPosition = onPlayTrackFromPosition,
                onToggleOffline = onToggleOffline
            )
        }

        entry<ChorusRoute.Account> {
            AccountScreen(
                activeAccount = activeAccount,
                buildInfo = buildInfo,
                useDynamicColor = useDynamicColor,
                isolatedFailureCount = isolatedFailureCount,
                diagnosticEvents = diagnosticEvents,
                bottomContentPadding = miniPlayerClearance,
                onActivateAccount = onActivateAccount,
                onSignOut = onSignOut,
                onSetDynamicColor = onSetDynamicColor
            )
        }

        entry<ChorusRoute.MusicSources> {
            MusicSourcesScreen(
                fixtures = fixtures,
                offlineRetainedKeys = offlineRetainedKeys,
                bottomContentPadding = miniPlayerClearance
            )
        }
    }

    BackHandler(enabled = isNowPlayingExpanded) {
        isNowPlayingExpanded = false
    }

    Box(modifier = modifier.fillMaxSize()) {
        NavigationSuiteScaffold(
            layoutType = layoutType,
            navigationSuiteItems = {
                CHORUS_TOP_LEVEL_DESTINATIONS.forEach { destination ->
                    val selected = navigationState.topLevelRoute == destination.route
                    item(
                        selected = selected,
                        onClick = {
                            navigator.selectTopLevel(destination.route)
                            onPersistTopLevelSection(sectionIdForRoute(destination.route))
                        },
                        icon = {
                            Icon(
                                imageVector = if (selected) destination.selectedIcon else destination.unselectedIcon,
                                contentDescription = destination.label
                            )
                        },
                        label = { Text(destination.label) },
                        modifier = Modifier.testTag("nav_tab_${destination.id}")
                    )
                }
            }
        ) {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                contentWindowInsets = WindowInsets(0.dp),
                topBar = {
                    TopAppBar(
                        title = {
                            Column {
                                Text(
                                    text = topBarTitle,
                                    style = MaterialTheme.typography.titleLargeEmphasized
                                )
                            }
                        },
                        navigationIcon = {
                            if (showBackButton) {
                                IconButton(
                                    onClick = { navigator.goBack() },
                                    modifier = Modifier
                                        .sizeIn(minWidth = metrics.minTouchTarget, minHeight = metrics.minTouchTarget)
                                        .testTag("top_bar_back")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                        contentDescription = "Navigate back"
                                    )
                                }
                            }
                        },
                        actions = {
                            if (currentRoute != ChorusRoute.MusicSources) {
                                IconButton(
                                    onClick = { navigator.openSecondary(ChorusRoute.MusicSources) },
                                    modifier = Modifier
                                        .sizeIn(minWidth = metrics.minTouchTarget, minHeight = metrics.minTouchTarget)
                                        .testTag("top_bar_sources")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Storage,
                                        contentDescription = "Music Sources"
                                    )
                                }
                            }
                            if (currentRoute != ChorusRoute.Account) {
                                IconButton(
                                    onClick = { navigator.openSecondary(ChorusRoute.Account) },
                                    modifier = Modifier
                                        .sizeIn(minWidth = metrics.minTouchTarget, minHeight = metrics.minTouchTarget)
                                        .testTag("top_bar_account")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AccountCircle,
                                        contentDescription = "Account"
                                    )
                                }
                            }
                        }
                    )
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    NavDisplay(
                        entries = navigationState.toDecoratedEntries(entryProvider),
                        onBack = { navigator.goBack() },
                        sceneStrategies = listOf(listDetailStrategy),
                        modifier = Modifier.fillMaxSize()
                    )

                    // Persistent Mini Player anchored above NavigationBar (compact) or bottom of content pane (rail).
                    if (hasMiniPlayer) {
                        ChorusMiniPlayer(
                            state = playbackState,
                            enabled = canPlay,
                            onExpand = { isNowPlayingExpanded = true },
                            onPlayPause = onPlayPause,
                            onNext = onNext,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(
                                    horizontal = metrics.contentHorizontalPadding,
                                    vertical = 10.dp
                                )
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = isNowPlayingExpanded && playbackState.currentItem != null,
            enter = if (reducedMotion) fadeIn() else slideInVertically { it } + fadeIn(),
            exit = if (reducedMotion) fadeOut() else slideOutVertically { it } + fadeOut()
        ) {
            ChorusNowPlayingOverlay(
                state = playbackState,
                offlineRetainedKeys = offlineRetainedKeys,
                isExpandedWidth = isExpandedWidth,
                foldPosture = foldPosture,
                enabled = canPlay,
                onCollapse = { isNowPlayingExpanded = false },
                onPlayPause = onPlayPause,
                onPrevious = onPrevious,
                onNext = onNext,
                onSeek = onSeek,
                onSpeedChange = onSpeedChange,
                onSelectQueueItem = onPlayTrack,
                onToggleOffline = onToggleOffline,
                onRecoverError = onRecoverError
            )
        }
    }
}
