package com.nedrichards.brooklet.wear

import androidx.wear.compose.material3.FilledTonalButton
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TitleCard
import kotlinx.coroutines.launch

@Composable
internal fun WatchButton(label: Int, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(label)) })
}

@Composable
private fun NavigationButton(label: String, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, modifier = Modifier.fillMaxWidth(), label = { Text(label) })
}

@Composable
internal fun WatchMenu(app: BrookletWearApplication, recent: () -> Unit, settings: () -> Unit, actions: () -> Unit) {
    val refresh = rememberWatchRefresh(app)
    val pending by app.repository.actions.collectAsStateWithLifecycle(initialValue = emptyList())
    WearList {
        item { ListHeader { Text(stringResource(R.string.app_name)) } }
        item { NavigationButton(stringResource(R.string.recent), recent) }
        if (pending.isNotEmpty()) item {
            NavigationButton(pluralStringResource(R.plurals.pending_count, pending.size, pending.size), actions)
        }
        item {
            Button(onClick = { app.scheduler.enqueueUserSync() }, enabled = refresh == WatchRefresh.Idle,
                modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(refresh.label)) })
        }
        item { NavigationButton(stringResource(R.string.settings), settings) }
    }
}

@Composable
internal fun RecentScreen(app: BrookletWearApplication, open: (Long) -> Unit) {
    val entries by remember(app) { app.repository.recent() }.collectAsStateWithLifecycle(initialValue = null)
    WearList {
        item { ListHeader { Text(stringResource(R.string.recent)) } }
        if (entries?.isEmpty() == true) item { Text(stringResource(R.string.no_recent)) }
        items(entries.orEmpty(), key = { it.id }) { entry ->
            TitleCard(onClick = { open(entry.id) }, modifier = Modifier.fillMaxWidth(),
                title = { Text(entry.title, maxLines = 3, overflow = TextOverflow.Ellipsis) },
                subtitle = { Text(entry.feedTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) })
        }
    }
}

@Composable
internal fun ActionsScreen(app: BrookletWearApplication, open: (Long) -> Unit) {
    val actions by app.repository.actions.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    WearList {
        item { ListHeader { Text(stringResource(R.string.pending)) } }
        if (actions?.isEmpty() == true) item { Text(stringResource(R.string.no_pending)) }
        actions.orEmpty().forEach { action ->
            val key = "${action.entryId}-${action.field}"
            item(key = key) {
                val field = when (action.field) {
                    "READ" -> if (action.desiredValue) R.string.mark_read else R.string.keep_unread
                    "STARRED" -> if (action.desiredValue) R.string.save else R.string.unsave
                    else -> R.string.send
                }
                TitleCard(onClick = { open(action.entryId) }, modifier = Modifier.fillMaxWidth(),
                    title = { Text(action.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    subtitle = { Text(stringResource(if (action.failed) R.string.failed else R.string.waiting, stringResource(field))) })
            }
            if (action.failed) item(key = "retry-$key") {
                WatchButton(R.string.retry) { scope.launch { app.repository.retry(action) } }
            }
        }
    }
}
