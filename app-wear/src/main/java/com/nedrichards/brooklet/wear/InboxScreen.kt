package com.nedrichards.brooklet.wear

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.LocalReduceMotion
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.RevealValue
import androidx.wear.compose.material3.SwipeToReveal
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TitleCard
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import androidx.wear.compose.material3.rememberRevealState
import androidx.work.WorkInfo
import com.nedrichards.brooklet.wear.data.WearEntrySummary
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal sealed interface InboxItem {
    data class Entry(val value: WearEntrySummary) : InboxItem
    data class Undo(val value: WearEntrySummary) : InboxItem
}

internal data class InboxUndoState(
    val index: Int,
    val entry: WearEntrySummary,
    val restoring: Boolean = false,
    val expiresAt: Long = 0L,
)

private val InboxUndoStateSaver = listSaver<InboxUndoState?, Any>(
    save = { state ->
        state?.let {
            listOf(
                it.index,
                it.entry.id,
                it.entry.feedTitle,
                it.entry.title,
                it.entry.publishedAt,
                it.entry.read,
                it.entry.starred,
                it.entry.hasBody,
                it.restoring,
                it.expiresAt,
            )
        }.orEmpty()
    },
    restore = { values ->
        if (values.size < 10 || values[9] as Long <= System.currentTimeMillis()) null else InboxUndoState(
            index = (values[0] as Number).toInt(),
            entry = WearEntrySummary(
                id = (values[1] as Number).toLong(),
                feedTitle = values[2] as String,
                title = values[3] as String,
                publishedAt = (values[4] as Number).toLong(),
                read = values[5] as Boolean,
                starred = values[6] as Boolean,
                hasBody = values[7] as Boolean,
            ),
            expiresAt = values[9] as Long,
        )
    },
)

internal fun inboxRows(inbox: List<WearEntrySummary>, undo: InboxUndoState?): List<InboxItem> {
    val rows = inbox
        .filterNot { it.id == undo?.entry?.id }
        .map<WearEntrySummary, InboxItem>(InboxItem::Entry)
        .toMutableList()
    undo?.let { rows.add(it.index.coerceIn(0, rows.size), InboxItem.Undo(it.entry)) }
    return rows
}

@Composable
internal fun InboxScreen(application: BrookletWearApplication, onOpen: (Long) -> Unit, onMenu: () -> Unit, onActions: () -> Unit, onStatus: () -> Unit) {
    val inbox by application.repository.inbox.collectAsStateWithLifecycle(initialValue = null)
    val sync by application.repository.syncState.collectAsStateWithLifecycle(initialValue = null)
    val online by remember(application) { application.networkAvailable() }
        .collectAsStateWithLifecycle(initialValue = true)
    val scope = rememberCoroutineScope()
    val transformation = rememberTransformationSpec()
    var undo by rememberSaveable(stateSaver = InboxUndoStateSaver) { mutableStateOf<InboxUndoState?>(null) }
    val actions by application.repository.actions.collectAsStateWithLifecycle(initialValue = emptyList())
    val undoDuration = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
        8_000L, containsText = true, containsControls = true) ?: 8_000L
    LaunchedEffect(undo) {
        if (undo != null) {
            delay(checkNotNull(undo).expiresAt - System.currentTimeMillis())
            undo = null
        }
    }
    LaunchedEffect(inbox, undo?.restoring) {
        val restoring = undo?.takeIf { it.restoring } ?: return@LaunchedEffect
        if (inbox?.any { it.id == restoring.entry.id } == true) undo = null
    }
    val listState = rememberTransformingLazyColumnState()
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val work = rememberWatchRefresh(application)
    var requestId by rememberSaveable { mutableStateOf<String?>(null) }
    val requestFlow = remember(requestId) {
        requestId?.let { id -> application.scheduler.userSyncWork(UUID.fromString(id)).map { id to it } } ?: flowOf(null)
    }
    val observedRequest by requestFlow.collectAsStateWithLifecycle(initialValue = null)
    val request = observedRequest?.takeIf { it.first == requestId }?.second
    var feedback by remember { mutableStateOf<String?>(null) }
    var arrival by remember { mutableStateOf(InboxArrival()) }
    val pullCompletion by WearSyncCoordinator.pullCompletions.collectAsStateWithLifecycle()
    val initialCompletion = remember { WearSyncCoordinator.pullCompletions.value }
    var arrivingIds by remember { mutableStateOf(emptySet<Long>()) }
    var arrivalWave by remember { mutableIntStateOf(0) }
    var refreshArrival by remember { mutableStateOf(false) }
    var jumping by remember { mutableStateOf(false) }
    var revealedRows by remember { mutableStateOf(emptySet<Long>()) }
    // The visual handoff is bounded. WorkManager retains delivery and a later
    // completion follows normal background arrival rules, preserving the viewport.
    var detached by rememberSaveable(requestId) { mutableStateOf(false) }
    val atTop = !listState.canScrollBackward
    RefreshTimeout(requestId, atTop) { detached = true }
    val refreshing = requestId != null && !detached
    val pulling = work == WatchRefresh.Running
    val canRequest = requestId == null && work == WatchRefresh.Idle
    val showNew: (Boolean) -> Unit = { fromRefresh ->
        refreshArrival = fromRefresh
        arrivingIds = arrival.newIds
        arrivalWave++
        arrival = arrival.reveal()
        // Only additions need a new anchor. Re-anchoring an unchanged Inbox can move its
        // headline independently of the refresh indicator as the held list is released.
        if (arrivingIds.isNotEmpty()) listState.requestScrollToItem(0)
    }
    val refresh = {
        if (canRequest) {
            feedback = null
            requestId = application.scheduler.enqueueUserSync().toString()
        }
    }
    LaunchedEffect(inbox, refreshing) { inbox?.let { arrival = arrival.receive(it, holdRemovals = refreshing) } }
    LaunchedEffect(pullCompletion) {
        if (pullCompletion != initialCompletion && !refreshing) {
            // Explicit refresh owns its handoff; don't publish its result a frame before WorkManager finishes.
            // Read after the completed pull, even if Room's last page is still in flight to the UI.
            arrival = arrival.completed(application.repository.inboxSnapshot())
        }
    }
    LaunchedEffect(observedRequest, requestId) {
        val observed = observedRequest ?: return@LaunchedEffect
        if (requestId == null || observed.first != requestId) return@LaunchedEffect
        val current = observed.second
        // Replacing unique work may delete the old row instead of emitting CANCELLED.
        if (current != null && !current.state.isFinished) return@LaunchedEffect
        feedback = when (current?.state) {
            WorkInfo.State.SUCCEEDED -> {
                arrival = arrival.completed(application.repository.inboxSnapshot())
                val unchanged = arrival.newIds.isEmpty()
                if (!detached && !listState.canScrollBackward && !listState.isScrollInProgress && revealedRows.isEmpty() && !jumping) {
                    // Publish the rows in the same frame that releases the held list. Do not run
                    // a second set of row springs against the viewport's settling movement.
                    showNew(true)
                }
                if (unchanged && !detached) "Up to date" else null
            }
            WorkInfo.State.CANCELLED, null -> "Refresh cancelled"
            else -> if (sync?.phase == "RECONNECT_REQUIRED") "Reconnect using phone" else "Couldn't refresh · try again"
        }
        if (current?.state != WorkInfo.State.SUCCEEDED) {
            arrival = arrival.receive(application.repository.inboxSnapshot())
        }
        if (!detached && !refreshArrival) {
            refreshArrival = true
            arrivalWave++
        }
        requestId = null
    }
    LaunchedEffect(feedback) { if (feedback != null) { delay(3_000); feedback = null } }
    LaunchedEffect(arrivalWave) {
        if (arrivalWave == 0) return@LaunchedEffect
        delay(700)
        arrivingIds = emptySet()
        refreshArrival = false
    }
    LaunchedEffect(arrival.newIds, atTop, listState.isScrollInProgress, refreshing, pulling, revealedRows, jumping) {
        if (arrival.newIds.isNotEmpty() && atTop && !listState.isScrollInProgress && !refreshing && !pulling && revealedRows.isEmpty() && !jumping) {
            delay(150)
            showNew(false)
        }
    }
    // Wait for the first Room snapshot before restoring the saved list anchor.
    if (arrival.displayedIds == null) {
        WatchLoading(R.string.loading)
        return
    }
    val rows = remember(arrival, undo) { inboxRows(arrival.entries, undo) }
    InboxRefreshLayout(
        state = listState,
        refreshing = refreshing,
        running = request?.state == WorkInfo.State.RUNNING,
        newCount = if (atTop) 0 else arrival.newIds.size,
        message = when {
            work == WatchRefresh.Queued -> stringResource(R.string.queued_count, arrival.entries.size)
            pulling && detached -> stringResource(R.string.running_count, arrival.entries.size)
            feedback != null -> feedback
            !online -> stringResource(R.string.offline_count, arrival.entries.size)
            else -> null
        },
        canRefresh = canRequest && revealedRows.isEmpty() && !jumping,
        canOpenHeader = revealedRows.isEmpty() && !jumping,
        onRefresh = refresh,
        onShowNew = {
            scope.launch {
                jumping = true
                try {
                    if (reduceMotion) listState.scrollToItem(0) else listState.animateScrollToItem(0)
                    showNew(false)
                } finally { jumping = false }
            }
        },
    ) { refreshModifier, refreshStatus ->
        WearList(listState = listState, modifier = refreshModifier, overscrollEffect = null) {
            item(key = "inbox-header") {
                InboxHeader(rows.count { it is InboxItem.Entry },
                    refreshStatus, onMenu)
            }
            if (sync?.phase == "RECONNECT_REQUIRED") item {
                WatchButton(R.string.reconnect, onStatus)
            }
            if (actions.any { it.failed }) item { WatchButton(R.string.failed_actions, onActions) }
            if (rows.isEmpty()) item {
                val label = when {
                    arrival.newIds.isNotEmpty() -> R.string.loading
                    !online -> R.string.no_cache
                    sync?.phase == "ERROR" -> R.string.load_error
                    sync?.phase == "RECONNECT_REQUIRED" -> R.string.no_cache
                    sync?.bootstrapped == true -> R.string.caught_up
                    pulling -> R.string.first_sync
                    else -> R.string.no_cache
                }
                Text(stringResource(label), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(12.dp))
            }
            if (rows.isEmpty() && sync?.phase == "ERROR" && canRequest) item { WatchButton(R.string.retry, refresh) }
            items(rows, contentType = { it::class }, key = { row -> when (row) { is InboxItem.Entry -> "entry-${row.value.id}"; is InboxItem.Undo -> "undo-${row.value.id}" } }) { row ->
                when (row) {
                    is InboxItem.Undo -> FilledTonalButton(
                        onClick = {
                            arrival = arrival.restore(row.value.id, undo?.index ?: 0)
                            undo = undo?.copy(restoring = true)
                            scope.launch {
                                runCatching { application.repository.setRead(row.value.id, false) }
                                    .onFailure { undo = undo?.copy(restoring = false) }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, transformation).animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = if (reduceMotion || refreshing || refreshArrival) null else spring(dampingRatio = .85f, stiffness = 420f)),
                        enabled = undo?.restoring != true,
                        label = { Text(if (undo?.restoring == true) stringResource(R.string.restoring) else stringResource(R.string.undo)) },
                        secondaryLabel = { Text(row.value.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                    is InboxItem.Entry -> {
                        val entranceModifier = if (row.value.id in arrivingIds && !reduceMotion && !refreshArrival) {
                            val entrance = remember(arrivalWave) { Animatable(-28f) }
                            LaunchedEffect(entrance) {
                                delay(arrivingIds.indexOf(row.value.id).coerceIn(0, 2) * 35L)
                                entrance.animateTo(0f, spring(dampingRatio = .82f, stiffness = 380f))
                            }
                            Modifier.graphicsLayer { translationY = with(density) { entrance.value.dp.toPx() } }
                        } else Modifier
                        InboxArticleRow(
                            entry = row.value,
                            onOpen = { onOpen(row.value.id) },
                            onRead = {
                                val index = arrival.entries.indexOfFirst { it.id == row.value.id }
                                val deadline = System.currentTimeMillis() + undoDuration
                                undo = InboxUndoState(index, row.value, expiresAt = deadline)
                                arrival = arrival.hide(row.value.id)
                                scope.launch {
                                    runCatching { application.repository.setRead(row.value.id, true, deadline) }
                                        .onFailure {
                                            arrival = arrival.restore(row.value.id, index)
                                            undo = null
                                        }
                                }
                            },
                            onStar = { scope.launch { application.repository.setStarred(row.value.id, !row.value.starred) } },
                            scrolling = listState.isScrollInProgress || jumping,
                            onRevealChanged = { revealed -> revealedRows = if (revealed) revealedRows + row.value.id else revealedRows - row.value.id },
                            modifier = entranceModifier.transformedHeight(this, transformation).animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = if (reduceMotion || refreshing || refreshArrival) null else spring(dampingRatio = .85f, stiffness = 420f)),
                        )
                    }
                }
            }
            item(key = "inbox-settings") {
                val status = when (sync?.phase) {
                    "ERROR" -> lastSyncLabel(sync?.lastSuccessfulSyncAt)
                    "RECONNECT_REQUIRED" -> "Reconnect using phone"
                    "CONNECTING", "PUSHING_ACTIONS", "PULLING_ENTRIES", "BOOTSTRAPPING", "PRUNING" -> "Syncing…"
                    else -> lastSyncLabel(sync?.lastSuccessfulSyncAt)
                }
                Button(
                    onClick = onStatus,
                    modifier = Modifier.fillMaxWidth(),
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text(stringResource(R.string.settings)) },
                    secondaryLabel = { Text(status, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }
        }
    }
}

@Composable
internal fun InboxHeader(unreadCount: Int, status: String?, onMenu: () -> Unit = {}) {
    ListHeader(modifier = Modifier.clickable(enabled = LocalHeaderEnabled.current,
        role = Role.Button, onClickLabel = stringResource(R.string.open_menu), onClick = onMenu)) {
        val unread = pluralStringResource(R.plurals.unread, unreadCount, unreadCount)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.app_name))
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = null,
                    modifier = Modifier.padding(start = 3.dp).size(15.dp))
            }
            // The title and status share fixed line counts, so status changes cannot resize the header.
            Text(status ?: unread, style = MaterialTheme.typography.labelSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics {
                    if (status != null) liveRegion = LiveRegionMode.Polite
                })
        }
    }
}

@Composable
private fun InboxArticleRow(entry: WearEntrySummary, onOpen: () -> Unit, onRead: () -> Unit, onStar: () -> Unit, scrolling: Boolean, modifier: Modifier = Modifier, onRevealChanged: (Boolean) -> Unit = {}) {
    val revealState = rememberRevealState()
    val markReadLabel = stringResource(R.string.mark_read)
    val starLabel = stringResource(if (entry.starred) R.string.unsave else R.string.save)
    val titleLines = if (LocalConfiguration.current.screenWidthDp >= 220) 3 else 2
    LaunchedEffect(revealState) {
        snapshotFlow { revealState.currentValue != RevealValue.Covered || revealState.targetValue != RevealValue.Covered }
            .distinctUntilChanged().collect { onRevealChanged(it) }
    }
    DisposableEffect(Unit) { onDispose { onRevealChanged(false) } }
    val scope = rememberCoroutineScope()
    val markRead = {
        scope.launch {
            // Reset the reveal state before Room removes the row. If Undo
            // restores the same keyed item, it must return covered rather than
            // replaying the completed swipe.
            revealState.snapTo(RevealValue.Covered)
            onRead()
        }
        Unit
    }
    LaunchedEffect(scrolling) {
        if (scrolling && revealState.currentValue != RevealValue.Covered) revealState.animateTo(RevealValue.Covered)
    }
    SwipeToReveal(
        revealState = revealState,
        onSwipePrimaryAction = markRead,
        modifier = modifier,
        primaryAction = {
            PrimaryActionButton(
                onClick = markRead,
                icon = { Icon(Icons.Default.Check, contentDescription = markReadLabel) },
                text = { Text(stringResource(R.string.read)) },
            )
        },
        secondaryAction = {
            SecondaryActionButton(
                onClick = {
                    onStar()
                    scope.launch { revealState.animateTo(RevealValue.Covered) }
                },
                icon = { Icon(if (entry.starred) Icons.Default.StarBorder else Icons.Default.Star, contentDescription = starLabel) },
            )
        },
    ) {
        TitleCard(
            onClick = onOpen,
            modifier = Modifier.fillMaxWidth().semantics {
                customActions = listOf(
                    CustomAccessibilityAction(markReadLabel) { markRead(); true },
                    CustomAccessibilityAction(starLabel) { onStar(); true },
                )
            },
            title = { Text(entry.title, maxLines = titleLines, overflow = TextOverflow.Ellipsis) },
            subtitle = {
                val prefix = if (!entry.hasBody) stringResource(R.string.online_only) + " · " else ""
                Text(prefix + entry.feedTitle.ifBlank { "Feed" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
            time = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(relativeTime(entry.publishedAt))
                    if (entry.starred) Icon(Icons.Default.Star, stringResource(R.string.saved),
                        Modifier.padding(start = 4.dp).size(14.dp))
                }
            },
        )
    }
}
