package com.nedrichards.brooklet.wear

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import kotlinx.coroutines.launch

internal fun syncRecoveryLabel(phase: String?, syncing: Boolean, queued: Boolean): Int? = when {
    phase == "RECONNECT_REQUIRED" -> R.string.reconnect
    phase == "ERROR" && !syncing && !queued -> R.string.retry
    else -> null
}

@Composable
internal fun StatusScreen(
    application: BrookletWearApplication,
    onActions: () -> Unit,
    onDisconnect: () -> Unit,
    onReconnect: () -> Unit,
) {
    val sync by application.repository.syncState.collectAsStateWithLifecycle(initialValue = null)
    val bytes by application.repository.bodyBytes.collectAsStateWithLifecycle(initialValue = 0L)
    val refresh = rememberWatchRefresh(application)
    val syncing = refresh == WatchRefresh.Running
    val queued = refresh == WatchRefresh.Queued
    val recovery = syncRecoveryLabel(sync?.phase, syncing, queued)
    WearList { _ ->
        item { ListHeader { Text(stringResource(R.string.settings)) } }
        item {
            Text(
                lastSyncLabel(sync?.lastSuccessfulSyncAt),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
        }
        if (syncing || queued) item {
            Text(
                stringResource(if (syncing) R.string.syncing else R.string.queued),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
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
        if (recovery != null) item {
            WatchButton(recovery) {
                if (recovery == R.string.reconnect) onReconnect()
                else application.scheduler.enqueueUserSync()
            }
        }
        item { Button(onClick = onActions, modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.pending)) }) }
        item { ListHeader { Text(stringResource(R.string.watch)) } }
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
                label = { Text(stringResource(R.string.disconnect)) },
                secondaryLabel = { Text(stringResource(R.string.remove_data)) },
            )
        }
    }
}

@Composable
internal fun DisconnectScreen(application: BrookletWearApplication, onDisconnected: () -> Unit) {
    val scope = rememberCoroutineScope()
    WearList { _ ->
        item { ListHeader { Text(stringResource(R.string.disconnect_question)) } }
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
                label = { Text(stringResource(R.string.confirm_disconnect)) },
            )
        }
    }
}
