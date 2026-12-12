package com.nedrichards.brooklet

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.LibraryBooks
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nedrichards.brooklet.model.Entry
import com.nedrichards.brooklet.model.DeliveryState
import com.nedrichards.brooklet.designsystem.BrookletHeadlineRow
import com.nedrichards.brooklet.designsystem.BrookletShapes
import com.nedrichards.brooklet.designsystem.BrookletSpacing
import com.nedrichards.brooklet.designsystem.BrookletSnackbarHost
import com.nedrichards.brooklet.designsystem.BrookletEmptyState
import kotlinx.coroutines.flow.collect
import com.nedrichards.brooklet.sync.SyncActivityState
import com.nedrichards.brooklet.sync.EntryRepository
import com.nedrichards.brooklet.sync.SyncScheduler
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import java.util.concurrent.TimeUnit

private enum class Destination(val label: String, val icon: ImageVector) {
    INBOX("Inbox", Icons.Rounded.Inbox),
    SAVED("Saved", Icons.Rounded.Bookmark),
    LIBRARY("Library", Icons.AutoMirrored.Rounded.LibraryBooks),
}

private data class InboxListPosition(
    val entryId: Long,
    val fallbackIndex: Int,
    val scrollOffset: Int,
)

private data class UndoViewportAnchor(
    val entryId: Long,
    val itemOffset: Int,
    val restoredIds: Set<Long>,
)

internal fun countNewLeadingInboxEntries(observedIds: Set<Long>?, currentIds: List<Long>): Int =
    observedIds?.let { observed -> currentIds.takeWhile { it !in observed }.size } ?: 0

/**
 * Remembers the live Inbox plus a small window of removals, rather than every
 * ID seen for the lifetime of the process. The active Undo batch is supplied
 * separately so even a large mark-all restoration is never reported as new.
 */
internal class InboxObservationTracker(
    private val recentRemovalLimit: Int = 256,
) {
    private var currentIds: Set<Long>? = null
    private var hasObservedPopulatedInbox = false
    private val recentRemovals = LinkedHashSet<Long>()

    fun observe(
        newIds: List<Long>,
        restoredIds: Set<Long> = emptySet(),
        reportNewEntries: Boolean = true,
    ): Int {
        val previous = currentIds
        val newCount = if (reportNewEntries && hasObservedPopulatedInbox) previous?.let { knownCurrent ->
            newIds.takeWhile { id ->
                id !in knownCurrent && id !in recentRemovals && id !in restoredIds
            }.size
        } ?: 0 else 0
        val newSet = newIds.toSet()
        previous?.forEach { id -> if (id !in newSet) recentRemovals += id }
        recentRemovals.removeAll(newSet)
        while (recentRemovals.size > recentRemovalLimit) {
            recentRemovals.remove(recentRemovals.first())
        }
        currentIds = newSet
        if (newSet.isNotEmpty()) hasObservedPopulatedInbox = true
        return newCount
    }

    internal val retainedRemovalCount: Int get() = recentRemovals.size
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainShell(
    application: BrookletApplication,
    accountId: Long,
    suppressNewEntryNotifications: Boolean = false,
    accountGeneration: Long = 0,
) {
    val undoFactory = remember(accountId, application.repository) {
        viewModelFactory {
            initializer {
                InboxUndoViewModel(
                    accountId = accountId,
                    repository = application.repository,
                    savedStateHandle = createSavedStateHandle(),
                )
            }
        }
    }
    val undoViewModel: InboxUndoViewModel = viewModel(
        key = "inbox-undo-$accountId-$accountGeneration",
        factory = undoFactory,
    )
    MainShellContent(
        application = application,
        accountId = accountId,
        repository = application.repository,
        scheduler = application.scheduler,
        undoViewModel = undoViewModel,
        suppressNewEntryNotifications = suppressNewEntryNotifications,
    )
}

@Composable
internal fun MainShellContent(
    application: BrookletApplication,
    accountId: Long,
    repository: EntryRepository,
    scheduler: SyncScheduler,
    undoViewModel: InboxUndoViewModel,
    suppressNewEntryNotifications: Boolean = false,
    settingsDao: com.nedrichards.brooklet.database.BrookletDao = application.database.dao(),
) = KeyboardWorkspaceHost {
    MainShellBody(application, accountId, repository, scheduler, undoViewModel, suppressNewEntryNotifications, settingsDao)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainShellBody(
    application: BrookletApplication,
    accountId: Long,
    repository: EntryRepository,
    scheduler: SyncScheduler,
    undoViewModel: InboxUndoViewModel,
    suppressNewEntryNotifications: Boolean = false,
    settingsDao: com.nedrichards.brooklet.database.BrookletDao = application.database.dao(),
) {
    val keyboard = LocalKeyboardWorkspace.current!!
    val context = androidx.compose.ui.platform.LocalContext.current
    val backDispatcher = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    var destination by rememberSaveable { mutableStateOf(Destination.INBOX) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var searchDestination by rememberSaveable { mutableStateOf<Destination?>(null) }
    var inboxActionsOpen by remember { mutableStateOf(false) }
    var readerId by rememberSaveable { mutableStateOf<Long?>(null) }
    var readerOrder by rememberSaveable { mutableStateOf(emptyList<Long>()) }
    val inboxFlow = remember(accountId, repository) { repository.inbox(accountId) }
    val savedFlow = remember(accountId, repository) { repository.saved(accountId) }
    val categoriesFlow = remember(accountId, repository) { repository.categories(accountId) }
    val feedsFlow = remember(accountId, repository) { repository.feeds(accountId) }
    val inbox by inboxFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val savedState = if (destination == Destination.SAVED) {
        savedFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    } else remember { mutableStateOf(emptyList()) }
    val categoriesState = if (destination == Destination.LIBRARY && searchDestination == null) {
        categoriesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    } else remember { mutableStateOf(emptyList()) }
    val feedsState = if (destination == Destination.LIBRARY && searchDestination == null) {
        feedsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    } else remember { mutableStateOf(emptyList()) }
    val saved by savedState
    val categories by categoriesState
    val feeds by feedsState
    val syncActivity by scheduler.activity.collectAsStateWithLifecycle(
        initialValue = com.nedrichards.brooklet.sync.SyncActivity(),
    )
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val undoUiState by undoViewModel.uiState.collectAsStateWithLifecycle()
    val mainContentState = rememberSaveableStateHolder()
    val inboxListState = rememberLazyListState()
    val latestInbox by rememberUpdatedState(inbox)
    var pendingInboxReturn by remember { mutableStateOf<InboxListPosition?>(null) }
    var inboxTopPulse by remember { mutableLongStateOf(0) }
    var inboxJumpJob by remember { mutableStateOf<Job?>(null) }
    val accessibilityManager = LocalAccessibilityManager.current
    var pendingSettingsMessage by remember { mutableStateOf<String?>(null) }
    var pendingUndoViewportAnchor by remember { mutableStateOf<UndoViewportAnchor?>(null) }
    val performUndo = {
        val pending = undoUiState.pending
        if (pending != null) {
            inboxListState.layoutInfo.visibleItemsInfo
                .firstOrNull { it.key is Long && it.key !in pending.entries.keys }
                ?.let { anchor ->
                    pendingUndoViewportAnchor = UndoViewportAnchor(
                        entryId = anchor.key as Long,
                        itemOffset = anchor.offset,
                        restoredIds = pending.entries.keys.toSet(),
                    )
                }
            undoViewModel.undo()
        }
    }
    androidx.compose.runtime.SideEffect { keyboard.restoredIds = undoUiState.restoredEntryIds }
    androidx.compose.runtime.DisposableEffect(keyboard) {
        onDispose {
            keyboard.global = { false }
            keyboard.article = { _, _ -> false }
            keyboard.restoredIds = emptySet()
        }
    }
    BackHandler(enabled = settingsOpen && readerId == null) { settingsOpen = false }
    BackHandler(enabled = searchDestination != null && readerId == null) { searchDestination = null }

    LaunchedEffect(undoUiState.pending?.generation) {
        val pending = undoUiState.pending ?: return@LaunchedEffect
        snackbar.currentSnackbarData?.dismiss()
        val result = snackbar.showSnackbar(
            message = pending.message,
            actionLabel = if (pending.retry) "Retry" else "Undo",
            withDismissAction = true,
            duration = if (pending.retry) SnackbarDuration.Long else SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) {
            performUndo()
        } else {
            undoViewModel.dismiss(pending.generation)
        }
    }
    LaunchedEffect(undoUiState.confirmation) {
        val confirmation = undoUiState.confirmation ?: return@LaunchedEffect
        snackbar.showSnackbar(
            message = confirmation,
            withDismissAction = true,
            duration = SnackbarDuration.Short,
        )
        undoViewModel.confirmationShown(confirmation)
    }
    LaunchedEffect(undoUiState.error) {
        val error = undoUiState.error ?: return@LaunchedEffect
        snackbar.showSnackbar(
            message = error,
            withDismissAction = true,
            duration = SnackbarDuration.Long,
        )
        undoViewModel.errorShown(error)
    }
    val undoFeedbackActive = undoUiState.pending != null ||
        undoUiState.confirmation != null || undoUiState.error != null
    val floatingUiBlocked = undoFeedbackActive || snackbar.currentSnackbarData != null
    LaunchedEffect(pendingSettingsMessage, settingsOpen, undoFeedbackActive) {
        if (!settingsOpen) {
            pendingSettingsMessage = null
            return@LaunchedEffect
        }
        val message = pendingSettingsMessage ?: return@LaunchedEffect
        // Settings feedback is only useful in Settings. Keep it queued behind
        // durable Undo feedback, but discard it when Settings is closed.
        if (undoFeedbackActive) return@LaunchedEffect
        snackbar.showSnackbar(
            message = message,
            withDismissAction = true,
            duration = SnackbarDuration.Short,
        )
        if (pendingSettingsMessage == message) pendingSettingsMessage = null
    }
    val inboxWorkspaceVisible = readerId == null && destination == Destination.INBOX &&
        searchDestination == null && !settingsOpen
    val latestInboxWorkspaceVisible by rememberUpdatedState(inboxWorkspaceVisible)
    val latestFloatingUiBlocked by rememberUpdatedState(floatingUiBlocked)
    LaunchedEffect(inboxWorkspaceVisible) {
        if (!inboxWorkspaceVisible) {
            inboxJumpJob?.cancel()
            pendingInboxReturn = null
            inboxTopPulse = 0
        }
    }
    LaunchedEffect(pendingInboxReturn, floatingUiBlocked) {
        if (pendingInboxReturn == null) return@LaunchedEffect
        if (!inboxWorkspaceVisible || floatingUiBlocked) {
            pendingInboxReturn = null
            return@LaunchedEffect
        }
        delay(accessibilityManager?.calculateRecommendedTimeoutMillis(
            originalTimeoutMillis = 4_000L,
            containsIcons = false,
            containsText = true,
            containsControls = true,
        ) ?: 4_000L)
        pendingInboxReturn = null
    }
    LaunchedEffect(pendingUndoViewportAnchor, inbox, destination) {
        val anchor = pendingUndoViewportAnchor ?: return@LaunchedEffect
        if (destination != Destination.INBOX || !inbox.mapTo(HashSet()) { it.id }.containsAll(anchor.restoredIds)) {
            return@LaunchedEffect
        }
        val anchorIndex = inbox.indexOfFirst { it.id == anchor.entryId }
        if (anchorIndex < 0) return@LaunchedEffect
        withFrameNanos { }
        inboxListState.scrollToItem(
            index = articleLazyListIndex(inbox, anchorIndex),
            scrollOffset = -anchor.itemOffset,
        )
        pendingUndoViewportAnchor = null
    }
    androidx.compose.runtime.SideEffect {
        keyboard.global = { command ->
            when (command) {
                InputCommand.BACK -> { backDispatcher?.onBackPressed(); true }
                InputCommand.UNDO -> if (!settingsOpen && undoUiState.pending != null) { performUndo(); true } else false
                InputCommand.SEARCH -> if (readerId == null && !settingsOpen) { searchDestination = destination; true } else false
                InputCommand.SYNC -> if (readerId == null && !settingsOpen) { scheduler.enqueueUserSync(); true } else false
                InputCommand.REFRESH -> if (readerId == null && !settingsOpen) { scheduler.enqueueManualRefresh(); true } else false
                InputCommand.SETTINGS -> if (readerId == null) { searchDestination = null; settingsOpen = true; true } else false
                InputCommand.INBOX, InputCommand.SAVED, InputCommand.LIBRARY -> if (readerId == null && !settingsOpen) {
                    searchDestination = null
                    destination = when (command) {
                        InputCommand.INBOX -> Destination.INBOX
                        InputCommand.SAVED -> Destination.SAVED
                        else -> Destination.LIBRARY
                    }
                    true
                } else false
                else -> false
            }
        }
        keyboard.article = { command, entry ->
            when (command) {
                InputCommand.READ -> {
                    if (!entry.read) undoViewModel.markRead(entry)
                    else scope.launch { repository.markRead(accountId, entry.id, false) }
                    true
                }
                InputCommand.SAVE -> { scope.launch { repository.setStarred(accountId, entry.id, !entry.starred) }; true }
                InputCommand.KARAKEEP -> { scope.launch { queueBookmark(context, repository, entry) }; true }
                InputCommand.BROWSER -> { openArticleInBrowser(context, entry); true }
                InputCommand.SHARE -> { shareArticle(context, entry); true }
                else -> false
            }
        }
    }
    val reader: @Composable (Long, Boolean) -> Unit = { activeReaderId, sideBySide ->
        ReaderScreen(
            accountId = accountId,
            entryId = activeReaderId,
            repository = repository,
            sideBySide = sideBySide,
            savePosition = { block, offset ->
                application.saveReaderPosition(accountId, activeReaderId, block, offset)
            },
            onBack = { readerId = null },
            onKeptUnread = {
                readerId = null
                scope.launch {
                    snackbar.showSnackbar(
                        message = "Kept unread",
                        withDismissAction = true,
                        duration = SnackbarDuration.Short,
                    )
                }
            },
            onPrevious = readerOrder.before(activeReaderId)?.let { { readerId = it } },
            onNext = readerOrder.after(activeReaderId)?.let { { readerId = it } },
            onUndo = performUndo,
            snackbarHost = { BrookletSnackbarHost(snackbar) },
        )
    }

    val markRead: (Entry) -> Unit = undoViewModel::markRead
    val markAllRead = { undoViewModel.markAllRead(inbox) }
    val open: (Entry, List<Entry>) -> Unit = { entry, list -> readerOrder = list.map { it.id }; readerId = entry.id }
    val jumpInboxToTop = jump@{
        if (inboxJumpJob?.isActive == true) return@jump
        val anchor = inboxListState.layoutInfo.visibleItemsInfo.firstOrNull { it.key is Long } ?: return@jump
        val entryId = anchor.key as Long
        val entryIndex = inbox.indexOfFirst { it.id == entryId }.takeIf { it >= 0 } ?: return@jump
        val position = InboxListPosition(entryId, entryIndex, (-anchor.offset).coerceAtLeast(0))
        // The hidden leading date header still occupies a lazy-list index.
        // Use the first article's position to recognize that visual top too.
        val wasAwayFromTop = inboxListState.canScrollBackward && (entryIndex > 0 || anchor.offset < 0)
        // A tap already at the top only replays the arrival cue.
        if (!wasAwayFromTop) {
            pendingInboxReturn = null
            inboxTopPulse++
            return@jump
        }
        pendingInboxReturn = null
        inboxJumpJob = scope.launch {
            inboxListState.animateScrollToItem(0)
            // Only signal arrival after a completed scroll. User gestures can
            // cancel it; a cancelled jump must not flash or offer a return.
            inboxTopPulse++
            if (!floatingUiBlocked && latestInboxWorkspaceVisible && !latestFloatingUiBlocked) {
                pendingInboxReturn = position
            }
        }
    }
    val returnToInboxPosition = {
        val position = pendingInboxReturn
        pendingInboxReturn = null
        if (position != null) {
            scope.launch {
                val currentEntries = latestInbox
                val targetIndex = currentEntries.indexOfFirst { it.id == position.entryId }
                    .takeIf { it >= 0 }
                    ?: position.fallbackIndex.coerceIn(0, currentEntries.lastIndex.coerceAtLeast(0))
                if (currentEntries.isNotEmpty()) {
                    inboxListState.animateScrollToItem(
                        articleLazyListIndex(currentEntries, targetIndex),
                        position.scrollOffset,
                    )
                }
            }
        }
    }
    val selectDestination: (Destination) -> Unit = { selected ->
        if (readerId != null) {
            readerId = null
            searchDestination = null
            destination = selected
        } else if (searchDestination != null) {
            searchDestination = null
            destination = selected
        } else if (selected == Destination.INBOX && destination == Destination.INBOX) {
            jumpInboxToTop()
        } else {
            destination = selected
        }
    }
    val mainTopBarActions: @Composable RowScope.() -> Unit = {
        if (destination == Destination.LIBRARY) {
            IconButton(onClick = { searchDestination = Destination.LIBRARY }) {
                Icon(Icons.Rounded.Search, "Search Library")
            }
        }
        when {
            syncActivity.isActive && syncActivity.userInitiated -> {
                IconButton(onClick = scheduler::cancelImmediate) {
                    Icon(Icons.Rounded.Close, "Stop sync")
                }
            }
            syncActivity.state == SyncActivityState.RUNNING -> {
                Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp).semantics {
                            contentDescription = "Syncing in background"
                        },
                        strokeWidth = 2.dp,
                    )
                }
            }
            destination != Destination.LIBRARY -> {
                IconButton(onClick = scheduler::enqueueUserSync) {
                    Icon(Icons.Rounded.Refresh, "Sync now")
                }
            }
        }
        Box {
            IconButton(onClick = { inboxActionsOpen = true }) {
                Icon(Icons.Rounded.MoreVert, "More actions")
            }
            DropdownMenu(expanded = inboxActionsOpen, onDismissRequest = { inboxActionsOpen = false }) {
                if (destination != Destination.LIBRARY) {
                    DropdownMenuItem(
                        text = { Text("Search") },
                        trailingIcon = { Text(shortcuts.first { it.command == InputCommand.SEARCH }.keys) },
                        leadingIcon = { Icon(Icons.Rounded.Search, null) },
                        onClick = {
                            inboxActionsOpen = false
                            searchDestination = destination
                        },
                    )
                }
                if (destination == Destination.INBOX && inbox.isNotEmpty()) DropdownMenuItem(
                    text = { Text("Mark all read") },
                    leadingIcon = { Icon(Icons.Rounded.DoneAll, null) },
                    onClick = { inboxActionsOpen = false; markAllRead() },
                )
                DropdownMenuItem(
                    text = { Text("Keyboard shortcuts") },
                    trailingIcon = { Text(shortcuts.first { it.command == InputCommand.HELP }.keys) },
                    onClick = { inboxActionsOpen = false; keyboard.showHelp = true },
                )
                DropdownMenuItem(
                    text = { Text("Settings") },
                    trailingIcon = { Text(shortcuts.first { it.command == InputCommand.SETTINGS }.keys) },
                    leadingIcon = { Icon(Icons.Rounded.Settings, null) },
                    onClick = { inboxActionsOpen = false; readerId = null; settingsOpen = true },
                )
            }
        }
    }

    val workspace: @Composable (Modifier, Boolean) -> Unit = { modifier, useRail ->
        val destinationState = rememberSaveableStateHolder()
        Scaffold(
            modifier = modifier,
            topBar = {
                if (searchDestination != null) {
                    TopAppBar(
                        modifier = Modifier.testTag("main-top-app-bar"),
                        title = { Text("Search ${searchDestination!!.label}") },
                        navigationIcon = {
                            IconButton(onClick = { searchDestination = null }) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Close search")
                            }
                        },
                    )
                } else if (settingsOpen) {
                    TopAppBar(
                        title = { Text("Settings") },
                        navigationIcon = {
                            IconButton(onClick = { settingsOpen = false }) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back")
                            }
                        },
                    )
                } else {
                    TopAppBar(
                        modifier = Modifier.testTag("main-top-app-bar"),
                        title = {
                            Text(
                                destination.label,
                                modifier = Modifier.testTag("main-top-app-bar-title"),
                            )
                        },
                        actions = mainTopBarActions,
                    )
                }
            },
            snackbarHost = { if (readerId == null) BrookletSnackbarHost(snackbar) },
            bottomBar = { if (!useRail && !settingsOpen) AppBar(destination, selectDestination) },
            floatingActionButton = {
                if (readerId == null && !settingsOpen && searchDestination == null && destination == Destination.LIBRARY &&
                    !(syncActivity.userInitiated && syncActivity.isActive) &&
                    syncActivity.state != SyncActivityState.RUNNING
                ) FloatingActionButton(onClick = { scheduler.enqueueManualRefresh() }) {
                    Icon(Icons.Rounded.Refresh, "Refresh feeds")
                }
            },
        ) { padding ->
            val activeSearchDestination = searchDestination
            if (activeSearchDestination != null) {
                ArticleSearchScreen(
                    workspaceLabel = activeSearchDestination.label,
                    accountId = accountId,
                    scope = when (activeSearchDestination) {
                        Destination.INBOX -> "inbox"
                        Destination.SAVED -> "saved"
                        Destination.LIBRARY -> "library"
                    },
                    repository = repository,
                    showLibraryFilters = activeSearchDestination == Destination.LIBRARY,
                    padding = padding,
                    floatingUiBlocked = floatingUiBlocked,
                    onOpen = open,
                )
            } else if (settingsOpen) {
                SettingsScreen(application, accountId, padding, settingsDao) { message ->
                    pendingSettingsMessage = message
                }
            } else {
                destinationState.SaveableStateProvider(destination.name) {
                    when (destination) {
                        Destination.INBOX -> EntryList(
                            entries = inbox,
                            emptyText = if (syncActivity.isActive) "No unread articles cached yet" else "You’re all caught up",
                            padding = padding,
                            triage = true,
                            isRefreshing = syncActivity.userInitiated && syncActivity.isActive,
                            onRefresh = scheduler::enqueueUserSync,
                            onRead = markRead,
                            listState = inboxListState,
                            onScrollToTop = jumpInboxToTop,
                            topPulse = inboxTopPulse,
                            onReturnFromTop = if (pendingInboxReturn != null && !floatingUiBlocked) returnToInboxPosition else null,
                            floatingUiBlocked = floatingUiBlocked,
                            restoredEntryIds = undoUiState.restoredEntryIds,
                            reportNewEntries = !suppressNewEntryNotifications,
                        ) { open(it, inbox) }
                        Destination.SAVED -> SavedList(
                            entries = saved,
                            emptyText = if (syncActivity.isActive) "No saved articles cached yet" else "Nothing saved yet",
                            padding = padding,
                            floatingUiBlocked = floatingUiBlocked,
                        ) { open(it, saved) }
                        Destination.LIBRARY -> LibraryScreen(
                            accountId = accountId,
                            repository = repository,
                            categories = categories,
                            feeds = feeds,
                            padding = padding,
                            handleBack = readerId == null,
                            floatingUiBlocked = floatingUiBlocked,
                            onOpen = open,
                        )
                    }
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compactLandscape = maxWidth >= 480.dp && maxWidth > maxHeight && maxHeight < 480.dp
        val useRail = compactLandscape || maxWidth >= 600.dp
        val activeReaderId = readerId
        val splitReader = compactLandscape && maxWidth >= 720.dp && activeReaderId != null
        val showWorkspace = activeReaderId == null || splitReader
        val listPaneWidth = (maxWidth * 0.34f).coerceIn(240.dp, 300.dp)
        val rowModifier = if (compactLandscape) {
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
        } else {
            Modifier
        }
        Row(rowModifier.fillMaxSize()) {
            if (useRail && !settingsOpen && (showWorkspace || compactLandscape)) {
                AppRail(destination, selectDestination, compact = compactLandscape)
            }
            DisposableEffect(splitReader) {
                onDispose { keyboard.listPaneFocused = false }
            }
            // Retain the list cursor and browse scope when the reader fills the window.
            if (showWorkspace) {
                mainContentState.SaveableStateProvider("main-content") {
                    val workspaceModifier = if (splitReader) {
                        Modifier.width(listPaneWidth)
                            .onFocusChanged { keyboard.listPaneFocused = it.hasFocus }.focusGroup()
                    } else {
                        Modifier.weight(1f)
                    }
                    workspace(workspaceModifier, useRail)
                }
            }
            if (activeReaderId != null) {
                if (splitReader) VerticalDivider()
                Box(Modifier.weight(1f).fillMaxHeight()) { reader(activeReaderId, splitReader) }
            }
        }
        // Library and search may register their own back handlers in the list pane.
        BackHandler(enabled = activeReaderId != null) { readerId = null }
    }
}

@Composable private fun AppBar(selected: Destination, select: (Destination) -> Unit) = NavigationBar(Modifier.keyboardControls().focusGroup().testTag("bottom-navigation")) {
    Destination.entries.forEach {
        NavigationBarItem(
            selected == it,
            { select(it) },
            { Icon(it.icon, it.label) },
            modifier = Modifier.testTag("destination-${it.name.lowercase()}"),
            label = { Text(it.label) },
        )
    }
}

@Composable
private fun AppRail(selected: Destination, select: (Destination) -> Unit, compact: Boolean) = NavigationRail(
    Modifier.fillMaxHeight().then(if (compact) Modifier.width(64.dp) else Modifier)
        .keyboardControls().focusGroup()
        .testTag(if (compact) "compact-navigation-rail" else "navigation-rail"),
) {
    Destination.entries.forEach {
        NavigationRailItem(
            selected == it,
            { select(it) },
            { Icon(it.icon, it.label) },
            modifier = Modifier.testTag("destination-${it.name.lowercase()}"),
            label = if (compact) null else ({ Text(it.label) }),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EntryList(
    entries: List<Entry>,
    emptyText: String,
    padding: PaddingValues,
    triage: Boolean,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onRead: (Entry) -> Unit,
    listState: LazyListState = rememberLazyListState(),
    onScrollToTop: (() -> Unit)? = null,
    topPulse: Long = 0,
    onReturnFromTop: (() -> Unit)? = null,
    floatingUiBlocked: Boolean = false,
    restoredEntryIds: Set<Long> = emptySet(),
    reportNewEntries: Boolean = true,
    onOpen: (Entry) -> Unit,
) {
    val observationTracker = remember { InboxObservationTracker() }
    var detectedNewEntries by remember { mutableLongStateOf(0) }
    var queuedNewEntries by remember { mutableLongStateOf(0) }
    var inboxLeadingHeaderVisible by remember(listState) {
        mutableStateOf(listState.firstVisibleItemIndex > 1 || listState.firstVisibleItemScrollOffset > 0)
    }
    val atTop by remember(listState) {
        derivedStateOf {
            !listState.canScrollBackward ||
                (!inboxLeadingHeaderVisible && listState.firstVisibleItemIndex <= 1 && listState.firstVisibleItemScrollOffset == 0)
        }
    }
    val scope = rememberCoroutineScope()
    val refreshState = rememberPullToRefreshState()
    var refreshAwaitingWorkManager by remember { mutableStateOf(false) }
    val displayRefreshing = isRefreshing || refreshAwaitingWorkManager

    androidx.compose.runtime.LaunchedEffect(listState, triage) {
        if (!triage) return@LaunchedEffect
        snapshotFlow {
            when {
                listState.isScrollInProgress || listState.firstVisibleItemIndex > 1 ||
                    listState.firstVisibleItemScrollOffset > 0 -> true
                !listState.canScrollBackward -> false
                else -> null
            }
        }.collect { visible -> if (visible != null) inboxLeadingHeaderVisible = visible }
    }

    // WorkManager reports the newly enqueued request asynchronously. Keep the
    // pull indicator active through that brief hand-off, then use its state for
    // the rest of the sync.
    androidx.compose.runtime.LaunchedEffect(isRefreshing) {
        if (isRefreshing) refreshAwaitingWorkManager = false
    }
    val requestRefresh = {
        refreshAwaitingWorkManager = true
        onRefresh()
    }

    androidx.compose.runtime.LaunchedEffect(entries, restoredEntryIds) {
        val currentIds = entries.map { it.id }
        detectedNewEntries += observationTracker.observe(
            newIds = currentIds,
            restoredIds = restoredEntryIds,
            reportNewEntries = reportNewEntries,
        )
    }
    androidx.compose.runtime.LaunchedEffect(detectedNewEntries) {
        if (detectedNewEntries == 0L) return@LaunchedEffect
        // Let LazyColumn apply the keyed insertion before deciding whether the
        // new leading rows are actually visible in the current viewport.
        withFrameNanos { }
        if (!atTop) queuedNewEntries += detectedNewEntries
        detectedNewEntries = 0
    }
    androidx.compose.runtime.LaunchedEffect(atTop) {
        if (atTop) queuedNewEntries = 0
    }

    Box(Modifier.fillMaxSize().padding(padding)) {
        PullToRefreshBox(
            isRefreshing = displayRefreshing,
            onRefresh = requestRefresh,
            modifier = Modifier.fillMaxSize(),
            state = refreshState,
            indicator = {
                PullToRefreshDefaults.Indicator(
                    modifier = Modifier.align(Alignment.TopCenter),
                    state = refreshState,
                    isRefreshing = displayRefreshing,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            },
        ) {
            if (entries.isEmpty()) {
                BrookletEmptyState(
                    text = emptyText,
                    icon = if (triage) Icons.Rounded.Inbox else Icons.Rounded.Bookmark,
                )
            } else {
                KeyboardArticleList(
                    entries = entries, onOpen = onOpen,
                    modifier = Modifier.fillMaxSize().testTag("entry-list").semantics {
                        if (!atTop && onScrollToTop != null) {
                            customActions = listOf(CustomAccessibilityAction("Scroll to top") {
                                onScrollToTop()
                                true
                            })
                        }
                    },
                    state = listState,
                    contentPadding = PaddingValues(bottom = 88.dp),
                ) { sections ->
                    articleItems(sections, showLeadingHeader = !triage || inboxLeadingHeaderVisible) { entry ->
                        Column(Modifier.animateItem()) {
                            if (triage) {
                                // Treat a completed swipe as a command, not as
                                // persistent UI state. Otherwise Undo can put
                                // this same keyed item back into the list with
                                // its old dismissed state and immediately mark
                                // it read again (and queue another snackbar).
                                val dismiss = rememberSwipeToDismissBoxState()
                                androidx.compose.runtime.LaunchedEffect(dismiss) {
                                    snapshotFlow { dismiss.settledValue }.collect { settledValue ->
                                        if (settledValue != SwipeToDismissBoxValue.Settled) {
                                            // Settle the keyed UI state before
                                            // Room can remove this row. Undo may
                                            // reinsert the same key immediately.
                                            dismiss.snapTo(SwipeToDismissBoxValue.Settled)
                                            onRead(entry)
                                        }
                                    }
                                }
                                SwipeToDismissBox(
                                    state = dismiss,
                                    backgroundContent = {
                                        Row(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                            Icon(Icons.Rounded.Check, null); Text("Mark read", fontWeight = FontWeight.Bold); Icon(Icons.Rounded.Check, null)
                                        }
                                    },
                                    content = { HeadlineRow(entry, { onRead(entry) }, { onOpen(entry) }) },
                                )
                            } else HeadlineRow(entry, null, { onOpen(entry) })
                            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .55f))
                        }
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = queuedNewEntries > 0 && !floatingUiBlocked && onReturnFromTop == null,
            enter = fadeIn() + scaleIn(initialScale = .92f),
            exit = fadeOut() + scaleOut(targetScale = .92f),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
        ) {
            Surface(
                shape = BrookletShapes.capsule,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                shadowElevation = 3.dp,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        if (onScrollToTop != null) {
                            onScrollToTop()
                        } else {
                            scope.launch { listState.animateScrollToItem(0) }
                        }
                    }) {
                        Text("$queuedNewEntries new ${if (queuedNewEntries == 1L) "article" else "articles"}")
                    }
                    IconButton(onClick = { queuedNewEntries = 0 }) {
                        Icon(Icons.Rounded.Close, "Dismiss new articles")
                    }
                }
            }
        }
        TopEdgePulse(
            generation = topPulse,
            modifier = Modifier.align(Alignment.TopCenter),
        )
        if (onReturnFromTop != null && !floatingUiBlocked) {
            Surface(
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
                shape = BrookletShapes.capsule,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                shadowElevation = 3.dp,
            ) {
                TextButton(onClick = onReturnFromTop) { Text("Go back") }
            }
        }
        ScrollToTopButton(
            listState = listState,
            enabled = queuedNewEntries == 0L && !floatingUiBlocked,
            onClick = onScrollToTop,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

@Composable
private fun HeadlineRow(entry: Entry, onRead: (() -> Unit)?, onOpen: () -> Unit) {
    val actions = onRead?.let { listOf(CustomAccessibilityAction("Mark read") { it(); true }) }.orEmpty()
    InputHeadlineRow(
        entry = entry,
        title = entry.title,
        metadata = entryMetadata(entry),
        onClick = onOpen,
        // Inbox is for quick triage; read state is expressed by membership,
        // not a heavier title. Library retains unread emphasis for browsing.
        isUnread = false,
        modifier = Modifier.background(MaterialTheme.colorScheme.surface).testTag("entry-${entry.id}")
            .semantics { customActions = actions },
    ) {
        if (onRead == null) Icon(Icons.AutoMirrored.Rounded.Article, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SavedList(
    entries: List<Entry>,
    emptyText: String,
    padding: PaddingValues,
    floatingUiBlocked: Boolean,
    onOpen: (Entry) -> Unit,
) {
    if (entries.isEmpty()) {
        BrookletEmptyState(
            text = emptyText,
            icon = Icons.Rounded.Bookmark,
            modifier = Modifier.padding(padding),
        )
    } else {
        val listState = rememberLazyListState()
        Box(Modifier.fillMaxSize().padding(padding)) {
            KeyboardArticleList(
                entries = entries, onOpen = onOpen,
                modifier = Modifier.fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(bottom = 88.dp),
            ) { sections ->
                articleItems(sections) { entry ->
                    Column(Modifier.animateItem()) {
                        InputHeadlineRow(entry, entry.title, entryMetadata(entry), { onOpen(entry) }, isUnread = !entry.read) {
                            SavedStatus(entry.deliveryState)
                        }
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .55f))
                    }
                }
            }
            ScrollToTopButton(
                listState,
                Modifier.align(Alignment.TopCenter),
                enabled = !floatingUiBlocked,
            )
        }
    }
}

@Composable
private fun SavedStatus(state: DeliveryState?) {
    val (icon, label) = when (state) {
        DeliveryState.QUEUED, DeliveryState.SENDING -> Icons.Rounded.CloudUpload to "Queued"
        DeliveryState.SAVED -> Icons.Rounded.CloudDone to "Saved"
        DeliveryState.NEEDS_ATTENTION -> Icons.Rounded.ErrorOutline to "Attention"
        null -> Icons.Rounded.Bookmark to "Starred"
    }
    val attention = state == DeliveryState.NEEDS_ATTENTION
    Surface(
        shape = BrookletShapes.capsule,
        color = if (attention) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        contentColor = if (attention) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.padding(horizontal = 8.dp),
    ) {
        Row(
            Modifier.padding(
                horizontal = BrookletSpacing.capsuleHorizontal,
                vertical = BrookletSpacing.capsuleVertical,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, Modifier.width(BrookletSpacing.capsuleIcon))
            Text(label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 5.dp))
        }
    }
}

private fun entryMetadata(entry: Entry) = listOfNotNull(
    entry.feedTitle.ifBlank { null },
    age(entry.publishedAt),
    entry.author?.takeIf(String::isNotBlank),
    "${entry.readingMinutes} min",
).joinToString(" · ")

private fun age(publishedAt: Long): String {
    val minutes = TimeUnit.MILLISECONDS.toMinutes((System.currentTimeMillis() - publishedAt).coerceAtLeast(0))
    return when { minutes < 60 -> "${minutes.coerceAtLeast(1)}m"; minutes < 1440 -> "${minutes / 60}h"; else -> "${minutes / 1440}d" }
}
private fun List<Long>.before(id: Long): Long? = indexOf(id).takeIf { it > 0 }?.let { this[it - 1] }
private fun List<Long>.after(id: Long): Long? = indexOf(id).takeIf { it >= 0 && it < lastIndex }?.let { this[it + 1] }
