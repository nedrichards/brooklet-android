package com.nedrichards.brooklet.wear

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.net.toUri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import androidx.wear.compose.foundation.LocalReduceMotion
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnState
import androidx.work.WorkInfo
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.RevealValue
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SwipeToReveal
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TitleCard
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import androidx.wear.compose.navigation3.rememberSwipeDismissableSceneStrategy
import androidx.wear.compose.material3.rememberRevealState
import androidx.wear.remote.interactions.RemoteActivityHelper
import com.nedrichards.brooklet.model.DocumentBlock
import com.nedrichards.brooklet.wear.data.WearEntrySummary
import com.nedrichards.brooklet.model.webUrl
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable private data object InboxDestination : NavKey
@Serializable private data class ReaderDestination(val entryId: Long) : NavKey
@Serializable private data object StatusDestination : NavKey
@Serializable private data object DisconnectDestination : NavKey
@Serializable private data object ReconnectDestination : NavKey

// Opening a reader can mark an article read. Only the private Tile entry point
// may supply an article id. The launcher always ignores external intent data.
class TileReaderActivity : MainActivity() {
    override fun tileEntryId(intent: Intent): Long? =
        intent.getLongExtra(EXTRA_ENTRY_ID, -1L).takeIf { it > 0 }

    companion object {
        const val EXTRA_ENTRY_ID = "com.nedrichards.brooklet.wear.ENTRY_ID"
    }
}

open class MainActivity : ComponentActivity() {
    private var deepLinkEntryId by mutableStateOf<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) deepLinkEntryId = tileEntryId(intent)
        setContent { BrookletWearApp(deepLinkEntryId) { deepLinkEntryId = null } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        deepLinkEntryId = tileEntryId(intent)
    }

    protected open fun tileEntryId(intent: Intent): Long? = null
}

@Composable
private fun BrookletWearApp(deepLinkEntryId: Long?, consumeDeepLink: () -> Unit) {
    val application = LocalContext.current.applicationContext as BrookletWearApplication
    val hasAccount by application.repository.hasAccount.collectAsStateWithLifecycle(initialValue = null)
    MaterialTheme {
        AppScaffold {
            // Wait for Room before deciding whether to request credentials.
            if (hasAccount == null) return@AppScaffold
            if (hasAccount == false) {
                SetupScreen(application.provisioning)
            } else {
                val backStack = rememberNavBackStack(InboxDestination)
                val scope = rememberCoroutineScope()
                LifecycleStartEffect(application) {
                    val check = scope.launch {
                        val sync = application.database.dao().syncState()
                        if (needsForegroundPull(sync, System.currentTimeMillis())) application.scheduler.enqueueForeground()
                    }
                    onStopOrDispose { check.cancel() }
                }
                LaunchedEffect(deepLinkEntryId) {
                    deepLinkEntryId?.let { id ->
                        backStack.add(ReaderDestination(id))
                        consumeDeepLink()
                    }
                }
                NavDisplay(
                    backStack = backStack,
                    sceneStrategies = listOf(rememberSwipeDismissableSceneStrategy()),
                    entryProvider = entryProvider {
                        entry<InboxDestination> {
                            InboxScreen(application, onOpen = { backStack.add(ReaderDestination(it)) }, onStatus = { backStack.add(StatusDestination) })
                        }
                        entry<ReaderDestination> { key ->
                            ReaderScreen(application, key.entryId) {
                                if (backStack.lastOrNull() == key) backStack.removeAt(backStack.lastIndex)
                            }
                        }
                        entry<StatusDestination> {
                            StatusScreen(
                                application,
                                onDisconnect = { backStack.add(DisconnectDestination) },
                                onReconnect = { backStack.add(ReconnectDestination) },
                            )
                        }
                        entry<ReconnectDestination> {
                            SetupScreen(application.provisioning, reconnect = true) {
                                if (backStack.lastOrNull() == ReconnectDestination) backStack.removeAt(backStack.lastIndex)
                            }
                        }
                        entry<DisconnectDestination> {
                            DisconnectScreen(application) {
                                backStack.clear()
                                backStack.add(InboxDestination)
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun SetupScreen(
    provisioning: WatchProvisioningManager,
    reconnect: Boolean = false,
    onConnected: () -> Unit = {},
) {
    val state by provisioning.state.collectAsState()
    val scope = rememberCoroutineScope()
    val directDevelopmentSetup = shouldUseEmbeddedDevelopmentCredentials(
        BuildConfig.DEBUG,
        BuildConfig.DEV_MINIFLUX_URL,
        BuildConfig.DEV_MINIFLUX_TOKEN,
    )
    var started by remember(provisioning, reconnect) { mutableStateOf(false) }
    LaunchedEffect(provisioning, reconnect) {
        started = true
        provisioning.beginSetup()
    }
    LaunchedEffect(started, state.status) {
        if (reconnect && started && state.status == "Connected") onConnected()
    }
    SetupContent(state, reconnect, directDevelopmentSetup) {
        scope.launch { provisioning.beginSetup() }
    }
}

@Composable
internal fun SetupContent(
    state: WatchSetupState,
    reconnect: Boolean,
    directDevelopmentSetup: Boolean,
    onRetry: () -> Unit,
) {
    val retry = if (state.retryAvailable && !state.requesting) EdgeAction("Try again", onRetry) else null
    WearList(edgeAction = retry) {
        item {
            ListHeader {
                Text(
                    when {
                        reconnect -> "Reconnect watch"
                        directDevelopmentSetup -> "Brooklet"
                        else -> "Set up Brooklet"
                    },
                    textAlign = TextAlign.Center,
                )
            }
        }
        if (reconnect) item {
            Text(
                "Approval replaces this watch's cached articles and queued watch actions. Phone and Miniflux data are unchanged.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
        item {
            Text(
                state.status,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

internal sealed interface InboxItem {
    data class Entry(val value: WearEntrySummary) : InboxItem
    data class Undo(val value: WearEntrySummary) : InboxItem
}

internal data class InboxUndoState(
    val index: Int,
    val entry: WearEntrySummary,
    val restoring: Boolean = false,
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
            )
        }.orEmpty()
    },
    restore = { values ->
        if (values.isEmpty()) null else InboxUndoState(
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
            restoring = values[8] as Boolean,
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
private fun InboxScreen(application: BrookletWearApplication, onOpen: (Long) -> Unit, onStatus: () -> Unit) {
    val inbox by application.repository.inbox.collectAsStateWithLifecycle(initialValue = null)
    val sync by application.repository.syncState.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    val transformation = rememberTransformationSpec()
    var undo by rememberSaveable(stateSaver = InboxUndoStateSaver) { mutableStateOf<InboxUndoState?>(null) }
    LaunchedEffect(undo) {
        if (undo != null) {
            delay(8_000)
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
    val workFlow = remember(application) { application.scheduler.syncWork }
    val work by workFlow.collectAsStateWithLifecycle(initialValue = null)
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
    val refreshing = requestId != null
    val pulling = work?.any { it.state == WorkInfo.State.RUNNING } == true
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
        if (requestId == null) {
            feedback = null
            requestId = application.scheduler.enqueueUserSync().toString()
        }
    }
    LaunchedEffect(inbox) { inbox?.let { arrival = arrival.receive(it, holdRemovals = refreshing) } }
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
                if (!listState.canScrollBackward && !listState.isScrollInProgress && revealedRows.isEmpty() && !jumping) {
                    // Publish the rows in the same frame that releases the held list. Do not run
                    // a second set of row springs against the viewport's settling movement.
                    showNew(true)
                }
                if (unchanged) "Up to date" else null
            }
            WorkInfo.State.CANCELLED, null -> "Refresh cancelled"
            else -> if (sync?.phase == "RECONNECT_REQUIRED") "Reconnect using phone" else "Couldn't refresh · try again"
        }
        if (current?.state != WorkInfo.State.SUCCEEDED) {
            arrival = arrival.receive(application.repository.inboxSnapshot())
        }
        if (!refreshArrival) {
            refreshArrival = true
            arrivalWave++
        }
        requestId = null
    }
    LaunchedEffect(feedback) { if (feedback != null) { delay(3_000); feedback = null } }
    LaunchedEffect(arrivalWave) { delay(700); arrivingIds = emptySet(); refreshArrival = false }
    val atTop = !listState.canScrollBackward
    LaunchedEffect(arrival.newIds, atTop, listState.isScrollInProgress, refreshing, pulling, revealedRows, jumping) {
        if (arrival.newIds.isNotEmpty() && atTop && !listState.isScrollInProgress && !refreshing && !pulling && revealedRows.isEmpty() && !jumping) {
            delay(150)
            showNew(false)
        }
    }
    val rows = remember(arrival, undo) { inboxRows(arrival.entries, undo) }
    InboxRefreshLayout(
        state = listState,
        refreshing = refreshing,
        running = request?.state == WorkInfo.State.RUNNING,
        newCount = if (atTop) 0 else arrival.newIds.size,
        message = feedback,
        canRefresh = revealedRows.isEmpty() && !jumping,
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
                InboxHeader(arrival.entries.size, refreshStatus)
            }
            if (rows.isEmpty()) item { Text("No unread articles", modifier = Modifier.fillMaxWidth().padding(16.dp)) }
            items(rows, key = { row -> when (row) { is InboxItem.Entry -> "entry-${row.value.id}"; is InboxItem.Undo -> "undo-${row.value.id}" } }) { row ->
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
                        label = { Text(if (undo?.restoring == true) "Restoring…" else "Undo mark read") },
                        secondaryLabel = { Text(row.value.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                    is InboxItem.Entry -> {
                        val entrance = remember { Animatable(if (row.value.id in arrivingIds && !reduceMotion && !refreshArrival) -28f else 0f) }
                        LaunchedEffect(arrivalWave, reduceMotion, refreshArrival) {
                            if (row.value.id in arrivingIds && !reduceMotion && !refreshArrival) {
                                entrance.snapTo(-28f)
                                delay(arrivingIds.indexOf(row.value.id).coerceIn(0, 2) * 35L)
                                entrance.animateTo(0f, spring(dampingRatio = .82f, stiffness = 380f))
                            } else entrance.snapTo(0f)
                        }
                        InboxArticleRow(
                            entry = row.value,
                            onOpen = { onOpen(row.value.id) },
                            onRead = {
                                val index = arrival.entries.indexOfFirst { it.id == row.value.id }
                                undo = InboxUndoState(index, row.value)
                                arrival = arrival.hide(row.value.id)
                                scope.launch {
                                    runCatching { application.repository.setRead(row.value.id, true) }
                                        .onFailure {
                                            arrival = arrival.restore(row.value.id, index)
                                            undo = null
                                        }
                                }
                            },
                            onStar = { scope.launch { application.repository.setStarred(row.value.id, !row.value.starred) } },
                            scrolling = listState.isScrollInProgress || jumping,
                            onRevealChanged = { revealed -> revealedRows = if (revealed) revealedRows + row.value.id else revealedRows - row.value.id },
                            modifier = Modifier.graphicsLayer { translationY = with(density) { entrance.value.dp.toPx() } }.transformedHeight(this, transformation).animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = if (reduceMotion || refreshing || refreshArrival) null else spring(dampingRatio = .85f, stiffness = 420f)),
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
                    label = { Text("Sync & settings") },
                    secondaryLabel = { Text(status, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }
        }
    }
}

@Composable
internal fun InboxHeader(unreadCount: Int, status: String?) {
    ListHeader {
        val unread = if (unreadCount == 1) "1 unread" else "$unreadCount unread"
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Brooklet")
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
                icon = { Icon(Icons.Default.Check, contentDescription = "Mark read") },
                text = { Text("Read") },
            )
        },
        secondaryAction = {
            SecondaryActionButton(
                onClick = onStar,
                icon = { Icon(if (entry.starred) Icons.Outlined.Star else Icons.Default.Star, contentDescription = if (entry.starred) "Unsave" else "Save") },
            )
        },
    ) {
        TitleCard(
            onClick = onOpen,
            modifier = Modifier.fillMaxWidth().semantics {
                customActions = listOf(
                    CustomAccessibilityAction("Mark read") { markRead(); true },
                    CustomAccessibilityAction(if (entry.starred) "Unsave" else "Save") { onStar(); true },
                )
            },
            title = { Text(entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            subtitle = { Text(entry.feedTitle.ifBlank { "Feed" }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            time = { Text(relativeTime(entry.publishedAt)) },
        )
    }
}

@Composable
private fun ReaderScreen(application: BrookletWearApplication, entryId: Long, onBack: () -> Unit) {
    val article by remember(application, entryId) { application.repository.reader(entryId) }
        .collectAsStateWithLifecycle(initialValue = null)
    val entry = article?.entry
    val blocks = article?.blocks.orEmpty()
    val karakeep by remember(application, entryId) { application.repository.karakeep(entryId) }
        .collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var keepUnreadRequested by rememberSaveable(entryId) { mutableStateOf(false) }
    val context = LocalContext.current
    val openPhone = rememberOpenOnPhone {
        message = it
        Toast.makeText(context, it, Toast.LENGTH_LONG).show()
    }
    var fetchAttempt by remember(entryId) { mutableIntStateOf(0) }
    var bodyFailure by remember(entryId) { mutableStateOf<String?>(null) }
    var positionLoaded by remember(entryId) { mutableStateOf(false) }
    var savedPosition by remember(entryId) { mutableStateOf<com.nedrichards.brooklet.wear.data.WearReaderPositionEntity?>(null) }
    LaunchedEffect(entryId) {
        savedPosition = application.repository.readerPosition(entryId)
        positionLoaded = true
    }
    DisposableEffect(entryId) {
        WearSyncCoordinator.readerOpened(entryId)
        onDispose { WearSyncCoordinator.readerClosed(entryId) }
    }
    val keepUnread: () -> Unit = {
        keepUnreadRequested = true
        scope.launch {
            runCatching { application.repository.setRead(entryId, false) }
                .onSuccess { message = null }
                .onFailure { message = "Could not keep this article unread" }
        }
    }
    LaunchedEffect(entryId, entry?.bodyBytes, fetchAttempt) {
        if (entry == null) return@LaunchedEffect
        bodyFailure = null
        if (entry.bodyBytes > 0) {
            application.repository.touchBody(entryId)
            return@LaunchedEffect
        }
        try {
            val available = withContext(Dispatchers.IO) {
                WearSyncCoordinator.exclusive {
                    WearSyncEngine(application.database.dao(), com.nedrichards.brooklet.wear.data.WearTokenCipher()).fetchBody(entryId)
                }.also { application.scheduler.requestTileUpdate() }
            }
            if (!available) bodyFailure = "Article body is unavailable"
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            bodyFailure = "Could not load this article"
        }
    }
    LaunchedEffect(entryId, blocks.isNotEmpty(), keepUnreadRequested) {
        if (shouldAutomaticallyMarkRead(blocks.isNotEmpty(), entry?.read == false, keepUnreadRequested)) {
            application.repository.setRead(entryId, true)
        }
    }
    if (!positionLoaded || article == null) {
        WearList { item { Text("Opening article…", modifier = Modifier.fillMaxWidth().padding(16.dp)) } }
        return
    }
    if (entry == null) {
        UnavailableArticle(onBack)
        return
    }
    // Never restore or checkpoint an article against a short placeholder list.
    if (blocks.isEmpty()) {
        WearList {
            item { ListHeader { Text(entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis) } }
            item {
                Text(
                    bodyFailure ?: if (entry.bodyBytes == 0) "Opening article…" else "Article body is unavailable",
                    modifier = Modifier.padding(horizontal = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (bodyFailure != null) item {
                Button(onClick = { fetchAttempt++ }, modifier = Modifier.fillMaxWidth(), label = { Text("Try again") })
            }
            item {
                Button(onClick = { openPhone(entry.url) }, modifier = Modifier.fillMaxWidth(), label = { Text("Open on phone") })
            }
        }
        return
    }
    val savePosition = remember(application, entryId) {
        { index: Int, offset: Int -> application.saveReaderPosition(entryId, index, offset) }
    }
    WearList(
        // A negative anchor pins the beginning to the top instead of centering an item.
        initialAnchorItemIndex = savedPosition?.anchorItemIndex ?: -1,
        initialAnchorItemScrollOffset = savedPosition?.anchorItemScrollOffset ?: 0,
        onPositionChanged = savePosition,
    ) { _ ->
        item { Spacer(Modifier.height(18.dp)) }
        item { Text(entry.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() }.fillMaxWidth().padding(horizontal = 12.dp)) }
        item {
            Button(
                onClick = keepUnread,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(if (keepUnreadRequested && !entry.read) "Kept unread" else "Keep unread") },
            )
        }
        message?.let { text -> item { Text(text, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 12.dp)) } }
        blocks.forEach { block ->
            item { ReaderBlock(block) }
            block.links().forEach { link ->
                item {
                    FilledTonalButton(
                        onClick = { openPhone(resolveLink(entry.url, link.url)) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(link.text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        secondaryLabel = { Text("Open link on phone") },
                    )
                }
            }
        }
        if (entry.bodyTruncated) item {
            Button(onClick = { openPhone(entry.url) }, modifier = Modifier.fillMaxWidth(), label = { Text("Continue on phone") })
        }
        item {
            Button(
                onClick = { scope.launch { application.repository.setStarred(entryId, !entry.starred) } },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(if (entry.starred) "Unsave" else "Save") },
            )
        }
        item {
            Button(
                onClick = { scope.launch { application.repository.sendToKarakeep(entryId) } },
                modifier = Modifier.fillMaxWidth(),
                label = {
                    Text(
                        when (karakeep?.state) {
                            "QUEUED" -> "Queued for Karakeep"
                            "NEEDS_ATTENTION" -> "Retry Karakeep"
                            "SAVED" -> "Sent to Karakeep"
                            else -> "Send to Karakeep"
                        },
                    )
                },
            )
        }
        item {
            Button(
                onClick = { openPhone(entry.url) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Open on phone") },
            )
        }
        item {
            Button(
                onClick = keepUnread,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(if (keepUnreadRequested && !entry.read) "Kept unread" else "Keep unread") },
            )
        }
        if (keepUnreadRequested && !entry.read) {
            item {
                Text(
                    "This article will stay in your Inbox",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        }
        item { Spacer(Modifier.height(28.dp)) }
    }
}

internal fun shouldAutomaticallyMarkRead(
    hasRenderableContent: Boolean,
    isUnread: Boolean,
    keepUnreadRequested: Boolean,
): Boolean = hasRenderableContent && isUnread && !keepUnreadRequested

@Composable
internal fun UnavailableArticle(onBack: () -> Unit) {
    WearList(edgeAction = EdgeAction("Back", onBack)) {
        item {
            Text("This article is no longer available", textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(16.dp))
        }
    }
}

@Composable
private fun ReaderBlock(block: DocumentBlock) {
    val modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
    when (block) {
        is DocumentBlock.Heading -> Text(block.text, style = if (block.level <= 2) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium, modifier = modifier.semantics { heading() })
        is DocumentBlock.Paragraph -> Text(block.text, style = MaterialTheme.typography.bodyLarge, modifier = modifier)
        is DocumentBlock.Quote -> Text("“${block.text}”", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
        is DocumentBlock.Code -> Column(modifier.background(MaterialTheme.colorScheme.surfaceContainer).padding(8.dp)) {
            block.language?.let { language ->
                Text(
                    language,
                    modifier = Modifier.padding(bottom = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(block.text, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        }
        is DocumentBlock.ListItem -> Text("  ".repeat(block.depth.coerceIn(0, 6)) + (block.ordinal?.let { "$it. " } ?: if (block.ordered) "1. " else "• ") + block.text, style = MaterialTheme.typography.bodyMedium, modifier = modifier)
        is DocumentBlock.Caption -> Text(block.text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
        is DocumentBlock.Table -> Text(block.rows.joinToString("\n") { it.joinToString(" · ") }, style = MaterialTheme.typography.bodySmall, modifier = modifier)
        is DocumentBlock.Image -> Unit
    }
}

private fun DocumentBlock.links() = when (this) {
    is DocumentBlock.Heading -> links
    is DocumentBlock.Paragraph -> links
    is DocumentBlock.Quote -> links
    is DocumentBlock.ListItem -> links
    is DocumentBlock.Caption -> links
    else -> emptyList()
}

@Composable
private fun rememberOpenOnPhone(onMessage: (String) -> Unit): (String) -> Unit {
    val context = LocalContext.current
    return remember(context, onMessage) {{ url: String ->
        val resolved = webUrl(url)
        if (resolved == null) {
            onMessage("This link cannot be opened")
        } else {
            runCatching {
                val future = RemoteActivityHelper(context).startRemoteActivity(Intent(Intent.ACTION_VIEW, resolved.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
                future.addListener({
                    runCatching { future.get() }.onFailure { onMessage("Phone unavailable. Try again when it is connected.") }
                }, context.mainExecutor)
            }.onFailure { onMessage("Phone unavailable. Try again when it is connected.") }
        }
    }}
}

private fun resolveLink(articleUrl: String, link: String): String = webUrl(link, articleUrl).orEmpty()

@Composable
private fun StatusScreen(
    application: BrookletWearApplication,
    onDisconnect: () -> Unit,
    onReconnect: () -> Unit,
) {
    val sync by application.repository.syncState.collectAsStateWithLifecycle(initialValue = null)
    val bytes by application.repository.bodyBytes.collectAsStateWithLifecycle(initialValue = 0L)
    var syncRequested by remember { mutableStateOf(false) }
    val syncing = sync?.phase in setOf("CONNECTING", "PUSHING_ACTIONS", "PULLING_ENTRIES", "BOOTSTRAPPING", "PRUNING")
    LaunchedEffect(sync?.phase) {
        if (syncing || sync?.phase == "COMPLETE" || sync?.phase == "ERROR" || sync?.phase == "RECONNECT_REQUIRED") {
            syncRequested = false
        }
    }
    WearList { _ ->
        item { ListHeader { Text("Sync & settings") } }
        item {
            Button(
                onClick = {
                    syncRequested = true
                    application.scheduler.enqueueUserSync()
                },
                enabled = !syncRequested && !syncing,
                modifier = Modifier.fillMaxWidth(),
                icon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                label = { Text(if (syncing) "Syncing…" else if (syncRequested) "Sync queued" else "Sync now") },
                secondaryLabel = { Text(lastSyncLabel(sync?.lastSuccessfulSyncAt)) },
            )
        }
        if (sync?.phase == "RECONNECT_REQUIRED") item {
            Button(
                onClick = onReconnect,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Reconnect using phone") },
            )
        }
        sync?.error?.let {
            item {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
            }
        }
        item { ListHeader { Text("Watch") } }
        item {
            Text(
                "Offline text · ${"%.1f".format(bytes / 1024f / 1024f)} MiB of 25 MiB",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
        }
        item {
            FilledTonalButton(
                onClick = onDisconnect,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Disconnect watch") },
                secondaryLabel = { Text("Removes Brooklet data from this watch") },
            )
        }
    }
}

@Composable
private fun DisconnectScreen(application: BrookletWearApplication, onDisconnected: () -> Unit) {
    val scope = rememberCoroutineScope()
    WearList { _ ->
        item { ListHeader { Text("Disconnect watch?") } }
        item {
            Text(
                "This removes Brooklet's account, offline articles and pending actions from this watch. Your phone and Miniflux account are not changed.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
        }
        item {
            Button(
                onClick = { scope.launch { application.disconnectAndDeleteWatchData(); onDisconnected() } },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.filledVariantButtonColors(),
                label = { Text("Disconnect and delete data") },
            )
        }
    }
}

private data class EdgeAction(val label: String, val onClick: () -> Unit)

@Composable
private fun WearList(
    modifier: Modifier = Modifier,
    edgeAction: EdgeAction? = null,
    initialAnchorItemIndex: Int = 0,
    initialAnchorItemScrollOffset: Int = 0,
    onPositionChanged: ((Int, Int) -> Unit)? = null,
    listState: TransformingLazyColumnState? = null,
    overscrollEffect: OverscrollEffect? = rememberOverscrollEffect(),
    content: androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope.(androidx.wear.compose.foundation.lazy.TransformingLazyColumnState) -> Unit,
) {
    val state = listState ?: rememberTransformingLazyColumnState(initialAnchorItemIndex, initialAnchorItemScrollOffset)
    LaunchedEffect(state, onPositionChanged) {
        if (onPositionChanged != null) {
            snapshotFlow {
                if (state.isScrollInProgress) null else state.anchorItemIndex to state.anchorItemScrollOffset
            }.collectLatest { position ->
                if (position != null) {
                    delay(500)
                    onPositionChanged(position.first, position.second)
                }
            }
        }
    }
    DisposableEffect(state, onPositionChanged) {
        onDispose {
            onPositionChanged?.invoke(state.anchorItemIndex, state.anchorItemScrollOffset)
        }
    }
    val list: @Composable BoxScope.(PaddingValues) -> Unit = { padding ->
        TransformingLazyColumn(
            state = state,
            contentPadding = padding,
            overscrollEffect = overscrollEffect,
            modifier = modifier.fillMaxSize(),
        ) {
            content(state)
        }
    }
    if (edgeAction == null) {
        ScreenScaffold(scrollState = state, content = list)
    } else {
        ScreenScaffold(
            scrollState = state,
            edgeButton = {
                EdgeButton(
                    onClick = edgeAction.onClick,
                    modifier = Modifier.scrollable(
                        state, Orientation.Vertical, reverseDirection = true, overscrollEffect = rememberOverscrollEffect(),
                    ),
                ) { Text(edgeAction.label) }
            },
            content = list,
        )
    }
}

private fun relativeTime(epochMillis: Long): String {
    val minutes = ((System.currentTimeMillis() - epochMillis).coerceAtLeast(0) / 60_000).toInt()
    return when {
        minutes < 1 -> "Now"
        minutes < 60 -> "${minutes}m"
        minutes < 24 * 60 -> "${minutes / 60}h"
        else -> "${minutes / (24 * 60)}d"
    }
}

private fun lastSyncLabel(epochMillis: Long?): String {
    val relative = epochMillis?.let(::relativeTime) ?: return "Not synced yet"
    return if (relative == "Now") "Last synced just now" else "Last synced $relative ago"
}
