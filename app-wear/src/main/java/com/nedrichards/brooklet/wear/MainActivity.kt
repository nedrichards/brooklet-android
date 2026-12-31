package com.nedrichards.brooklet.wear

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import androidx.wear.compose.navigation3.rememberSwipeDismissableSceneStrategy
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable private data object InboxDestination : NavKey
@Serializable private data class ReaderDestination(val entryId: Long, val inspect: Boolean = false) : NavKey
@Serializable private data object MenuDestination : NavKey
@Serializable private data object RecentDestination : NavKey
@Serializable private data object ActionsDestination : NavKey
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
        setContent {
            val now by remember { watchMinutes() }.collectAsStateWithLifecycle(initialValue = System.currentTimeMillis())
            androidx.compose.runtime.CompositionLocalProvider(LocalWatchTime provides now) {
                BrookletWearApp(deepLinkEntryId) { deepLinkEntryId = null }
            }
        }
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
                val scope = rememberCoroutineScope()
                LifecycleStartEffect(application) {
                    val check = scope.launch {
                        val sync = application.database.dao().syncState()
                        if (needsForegroundPull(sync, System.currentTimeMillis())) application.scheduler.enqueueForeground()
                    }
                    onStopOrDispose { check.cancel() }
                }
                WatchNavigation(application, deepLinkEntryId, consumeDeepLink)
            }
        }
    }
}

@Composable
internal fun WatchNavigation(
    application: BrookletWearApplication,
    deepLinkEntryId: Long? = null,
    consumeDeepLink: () -> Unit = {},
) {
    val backStack = rememberNavBackStack(InboxDestination)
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
                InboxScreen(application, onOpen = { backStack.add(ReaderDestination(it)) },
                    onMenu = { backStack.add(MenuDestination) },
                    onActions = { backStack.add(ActionsDestination) },
                    onStatus = { backStack.add(StatusDestination) })
            }
            entry<MenuDestination> {
                WatchMenu(application, { backStack.add(RecentDestination) },
                    { backStack.add(StatusDestination) }, { backStack.add(ActionsDestination) })
            }
            entry<RecentDestination> {
                RecentScreen(application) { backStack.add(ReaderDestination(it)) }
            }
            entry<ActionsDestination> {
                ActionsScreen(application) { backStack.add(ReaderDestination(it, inspect = true)) }
            }
            entry<ReaderDestination> { key ->
                ReaderScreen(application, key.entryId, inspect = key.inspect) {
                    if (backStack.lastOrNull() == key) backStack.removeAt(backStack.lastIndex)
                }
            }
            entry<StatusDestination> {
                StatusScreen(
                    application,
                    onActions = { backStack.add(ActionsDestination) },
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
    val session = remember(provisioning, reconnect) { if (reconnect) ReconnectSession() else null }
    DisposableEffect(session) { onDispose { session?.cancel() } }
    var started by remember(provisioning, reconnect) { mutableStateOf(false) }
    LaunchedEffect(provisioning, reconnect) {
        started = true
        provisioning.beginSetup(session)
    }
    LaunchedEffect(started, state.status) {
        if (reconnect && started && state.status == "Connected") onConnected()
    }
    SetupContent(state, reconnect, directDevelopmentSetup) {
        scope.launch { provisioning.beginSetup(session) }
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

@Composable
internal fun relativeTime(epochMillis: Long): String {
    val minutes = ((LocalWatchTime.current - epochMillis).coerceAtLeast(0) / 60_000).toInt()
    return when {
        minutes < 1 -> "Now"
        minutes < 60 -> "${minutes}m"
        minutes < 24 * 60 -> "${minutes / 60}h"
        else -> "${minutes / (24 * 60)}d"
    }
}

@Composable
internal fun lastSyncLabel(epochMillis: Long?): String {
    val relative = if (epochMillis != null) relativeTime(epochMillis) else return "Not synced yet"
    return if (relative == "Now") "Last synced just now" else "Last synced $relative ago"
}
