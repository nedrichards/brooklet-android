package com.nedrichards.brooklet.wear

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import androidx.wear.remote.interactions.RemoteActivityHelper
import com.nedrichards.brooklet.model.DocumentBlock
import com.nedrichards.brooklet.model.webUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import com.nedrichards.brooklet.model.launchReaderAction
import kotlinx.coroutines.withContext

@Composable
internal fun ReaderScreen(application: BrookletWearApplication, entryId: Long, inspect: Boolean = false, onBack: () -> Unit) {
    val article by remember(application, entryId) { application.repository.reader(entryId) }
        .collectAsStateWithLifecycle(initialValue = null)
    val entry = article?.entry
    val blocks = article?.blocks.orEmpty()
    val karakeep by remember(application, entryId) { application.repository.karakeep(entryId) }
        .collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()

    var keepUnreadRequested by rememberSaveable(entryId) { mutableStateOf(false) }
    val context = LocalContext.current
    val openPhone = rememberOpenOnPhone {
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
        scope.launchReaderAction(onFailure = {
            keepUnreadRequested = false
            Toast.makeText(context, "Could not keep this article unread", Toast.LENGTH_LONG).show()
        }) { application.repository.setRead(entryId, false) }
    }
    val actionFailed = {
        Toast.makeText(context.applicationContext, "Could not save article", Toast.LENGTH_LONG).show()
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
        if (shouldAutomaticallyMarkRead(blocks.isNotEmpty(), entry?.read == false, keepUnreadRequested, inspect)) {
            application.repository.setRead(entryId, true)
        }
    }
    if (!positionLoaded || article == null) {
        WatchLoading(R.string.article_loading)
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
                    bodyFailure ?: if (entry.bodyBytes == 0) stringResource(R.string.article_loading) else "Article body is unavailable",
                    modifier = Modifier.padding(horizontal = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (bodyFailure != null) item {
                Button(onClick = { fetchAttempt++ }, modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.retry)) })
            }
            item {
                Button(onClick = { openPhone(entry.url) }, modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.open_phone)) })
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
        edgeAction = EdgeAction(
            stringResource(if (keepUnreadRequested && !entry.read) R.string.kept_unread else R.string.keep_unread),
            keepUnread,
        ),
    ) { _ ->
        item { Spacer(Modifier.height(18.dp)) }
        item { Text(entry.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() }.fillMaxWidth().padding(horizontal = 12.dp)) }
        items(blocks, contentType = { it::class }) { block ->
            Column {
                ReaderBlock(block)
                val links = block.links()
                if (links.isNotEmpty()) {
                    var expanded by rememberSaveable { mutableStateOf(false) }
                    FilledTonalButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(if (expanded) stringResource(R.string.hide_links)
                            else pluralStringResource(R.plurals.links, links.size, links.size)) },
                    )
                    if (expanded) links.forEach { link ->
                        Spacer(Modifier.height(4.dp))
                        FilledTonalButton(
                            onClick = { openPhone(resolveLink(entry.url, link.url)) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(link.text, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            secondaryLabel = { Text(stringResource(R.string.open_phone)) },
                        )
                    }
                }
            }
        }
        item {
            Button(
                onClick = { scope.launchReaderAction(actionFailed) { application.repository.setStarred(entryId, !entry.starred) } },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(if (entry.starred) stringResource(R.string.unsave) else stringResource(R.string.save)) },
            )
        }
        item {
            Button(
                enabled = karakeep?.state !in setOf("SAVED", "QUEUED"),
                onClick = { scope.launchReaderAction(actionFailed) { application.repository.sendToKarakeep(entryId) } },
                modifier = Modifier.fillMaxWidth(),
                label = {
                    Text(
                        when (karakeep?.state) {
                            "QUEUED" -> stringResource(R.string.sending)
                            "NEEDS_ATTENTION" -> stringResource(R.string.retry_send)
                            "SAVED" -> stringResource(R.string.sent)
                            else -> stringResource(R.string.send)
                        },
                    )
                },
            )
        }
        item {
            Button(
                onClick = { openPhone(entry.url) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(if (entry.bodyTruncated) stringResource(R.string.continue_phone) else stringResource(R.string.open_phone)) },
            )
        }
        if (keepUnreadRequested && !entry.read) {
            item {
                Text(
                    stringResource(R.string.keep_info),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        }
    }
}

internal fun shouldAutomaticallyMarkRead(
    hasRenderableContent: Boolean,
    isUnread: Boolean,
    keepUnreadRequested: Boolean,
    inspect: Boolean = false,
): Boolean = hasRenderableContent && isUnread && !keepUnreadRequested && !inspect

@Composable
internal fun UnavailableArticle(onBack: () -> Unit) {
    WearList(edgeAction = EdgeAction("Back", onBack)) {
        item {
            Text(stringResource(R.string.unavailable), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(16.dp))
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
