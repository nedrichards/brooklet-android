package com.nedrichards.brooklet

import android.content.Intent
import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.foundation.focusable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.key
import kotlinx.coroutines.flow.map
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import androidx.compose.material.icons.rounded.MarkEmailUnread
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import com.nedrichards.brooklet.model.DocumentBlock
import com.nedrichards.brooklet.designsystem.BrookletSpacing
import com.nedrichards.brooklet.designsystem.BrookletWidths
import com.nedrichards.brooklet.network.ArticleImageClient
import com.nedrichards.brooklet.sync.EntryRepository
import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import com.nedrichards.brooklet.model.webUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import com.nedrichards.brooklet.model.launchReaderAction
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow

// Bound encoded buffers and decoded bitmaps together, even across different image hosts.
private val imageLoads = Semaphore(2)
private val articleImages by lazy { ArticleImageClient() }
private val articleImageCache by lazy {
    val maxMemoryKiB = (Runtime.getRuntime().maxMemory() / 1024).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val cacheSizeKiB = (maxMemoryKiB / 16).coerceIn(8 * 1024, 32 * 1024)
    object : LruCache<String, ImageBitmap>(cacheSizeKiB) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            ((value.width.toLong() * value.height * 4) / 1024).coerceAtLeast(1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }
}

internal fun clearReaderCaches() {
    articleImageCache.evictAll()
    articleTextCache.evictAll()
}

private data class ArticleTextKey(val html: String, val articleUrl: String, val linkColor: Color)
private val articleTextCache = object : LruCache<ArticleTextKey, AnnotatedString>(2 * 1024 * 1024) {
    override fun sizeOf(key: ArticleTextKey, value: AnnotatedString): Int =
        ((key.html.length.toLong() + key.articleUrl.length + value.length) * 2 +
            (value.spanStyles.size + value.getLinkAnnotations(0, value.length).size) * 128L)
            .coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
}

private data class ReaderSnapshot(val entry: com.nedrichards.brooklet.model.Entry?)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    accountId: Long,
    entryId: Long,
    repository: EntryRepository,
    savePosition: (block: Int, offset: Int) -> Unit,
    onBack: () -> Unit,
    onKeptUnread: () -> Unit,
    onPrevious: (() -> Unit)?,
    onNext: (() -> Unit)?,
    snackbarHost: @Composable () -> Unit = {},
    onUndo: () -> Unit = {},
    sideBySide: Boolean = false,
) {
    val snapshot = key(accountId, entryId, repository) {
        val entryFlow = remember { repository.entry(accountId, entryId).map(::ReaderSnapshot) }
        entryFlow.collectAsStateWithLifecycle(initialValue = null).value
    } ?: return FullScreenProgress()
    val current = snapshot.entry
    if (current == null) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("This article is no longer available", style = MaterialTheme.typography.titleMedium)
            FilledTonalButton(onClick = onBack) { Text("Back") }
        }
        return
    }
    val listState = remember(accountId, entryId) { LazyListState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var managePublicLink by remember(accountId, entryId) { mutableStateOf(false) }
    MarkEntryReadOnOpen(entryId, current.id, current.read) { repository.markRead(accountId, entryId, true) }
    PersistReaderPosition(
        entryId = entryId,
        loadedEntryId = current.id,
        listState = listState,
        loadPosition = { repository.position(accountId, entryId).first() },
        savePosition = savePosition,
    )

    val hasImages = remember(current.blocks) { current.blocks.any { it is DocumentBlock.Image } }
    val online = hasImages && rememberOnlineState()
    val keyboard = LocalKeyboardWorkspace.current
    val contentFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    val density = LocalDensity.current
    val actionScope = key(accountId, entryId) { rememberCoroutineScope() }
    val actionFailed = {
        Toast.makeText(context.applicationContext, "Could not update article", Toast.LENGTH_LONG).show()
    }
    val keepUnread = {
        actionScope.launchReaderAction(actionFailed, onKeptUnread) {
            repository.markRead(accountId, entryId, false)
        }
    }
    val save = {
        actionScope.launchReaderAction(actionFailed) { repository.setStarred(accountId, entryId, !current.starred) }
    }
    val karakeep = {
        actionScope.launchReaderAction(actionFailed) { queueBookmark(context.applicationContext, repository, current) }
    }
    val handle: (InputCommand) -> Boolean = { command ->
        when (command) {
            InputCommand.READ -> {
                // Opening already marks read. Treat the loaded reader as read even
                // before Room emits that write, so a quick R reliably keeps unread.
                keepUnread()
                true
            }
            InputCommand.UNDO -> { onUndo(); true }
            InputCommand.SAVE -> { save(); true }
            InputCommand.KARAKEEP -> { karakeep(); true }
            InputCommand.BROWSER -> { openArticleInBrowser(context, current); true }
            InputCommand.SHARE -> { shareArticle(context, current); true }
            InputCommand.PREVIOUS -> if (onPrevious != null) { onPrevious(); true } else false
            InputCommand.NEXT -> if (onNext != null) { onNext(); true } else false
            InputCommand.FIRST -> { scope.launch { listState.scrollToItem(0) }; true }
            InputCommand.LAST -> { scope.launch { listState.scrollToItem((listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)) }; true }
            InputCommand.DOWN, InputCommand.UP, InputCommand.PAGE_DOWN, InputCommand.PAGE_UP, InputCommand.SPACE -> {
                val page = (listState.layoutInfo.viewportEndOffset - listState.layoutInfo.viewportStartOffset) * .9f
                val amount = if (command in setOf(InputCommand.UP, InputCommand.DOWN)) with(density) { 48.dp.toPx() } else page
                scope.launch { listState.scrollBy(if (command in setOf(InputCommand.UP, InputCommand.PAGE_UP)) -amount else amount) }
                true
            }
            else -> false
        }
    }
    if (managePublicLink) {
        PublicLinkDialog(
            createLink = { repository.shareEntry(accountId, entryId) },
            revokeLink = { repository.unshareEntry(accountId, entryId) },
            onShare = { shareUrl(context, it) },
            onDismiss = { managePublicLink = false },
        )
    }
    val latestHandle by androidx.compose.runtime.rememberUpdatedState(handle)
    androidx.compose.runtime.DisposableEffect(keyboard) {
        val callback: (InputCommand) -> Boolean = { latestHandle(it) }
        keyboard?.readerContent = callback
        onDispose { if (keyboard?.readerContent === callback) keyboard.readerContent = null }
    }
    LaunchedEffect(entryId, sideBySide) { contentFocus.requestFocus() }
    val links = remember(context) {
        object : UriHandler {
            override fun openUri(uri: String) = launchWebAction(context, uri, share = false)
        }
    }
    CompositionLocalProvider(LocalUriHandler provides links) {
        Scaffold(
            snackbarHost = snackbarHost,
            topBar = {
                ReaderTopAppBar(
                    entry = current,
                    onBack = onBack,
                    onKeepUnread = keepUnread,
                    onOpenInBrowser = { openArticleInBrowser(context, current) },
                    onSave = save,
                    onSendToKarakeep = karakeep,
                    onShareUrl = { shareArticle(context, current) },
                    supportsPublicSharing = { repository.supportsPublicSharing(accountId) },
                    onManagePublicLink = { managePublicLink = true },
                )
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                LazyColumn(
                    Modifier.widthIn(max = BrookletWidths.reading).fillMaxWidth().align(Alignment.TopCenter).testTag("reader-content")
                        .focusRequester(contentFocus).onKeyEvent { event ->
                            val command = shortcutCommand(event)
                            if (command == null) false
                            else if (event.nativeKeyEvent.repeatCount > 0 && command !in repeatingCommands) true
                            else latestHandle(command)
                        }.focusable(),
                    state = listState,
                ) {
                    item {
                        Column(Modifier.padding(horizontal = BrookletSpacing.screenCompact, vertical = 14.dp)) {
                            Text(current.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                            val byline = listOfNotNull(
                                current.author?.takeIf { it.isNotBlank() },
                                current.feedTitle.takeIf { it.isNotBlank() },
                                current.readingMinutes.takeIf { it > 0 }?.let { "$it min read" },
                            )
                            if (byline.isNotEmpty()) {
                                Text(
                                    byline.joinToString(" · "), Modifier.padding(top = 6.dp),
                                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    items(
                        count = current.blocks.size,
                        contentType = { current.blocks[it]::class },
                    ) { index -> DocumentBlockView(current.blocks[index], current.url, online) }
                    item {
                        HorizontalDivider(Modifier.padding(top = 20.dp))
                        FlowRow(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            FilledTonalButton(onClick = { onPrevious?.invoke() }, enabled = onPrevious != null) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, null)
                                Spacer(Modifier.width(8.dp))
                                Text("Previous")
                            }
                            FilledTonalButton(onClick = { onNext?.invoke() }, enabled = onNext != null) {
                                Text("Next")
                                Spacer(Modifier.width(8.dp))
                                Icon(Icons.AutoMirrored.Rounded.ArrowForward, null)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Restore once; later checkpoints must never become scroll commands. */
@Composable
internal fun PersistReaderPosition(
    entryId: Long,
    loadedEntryId: Long?,
    listState: LazyListState,
    loadPosition: suspend () -> com.nedrichards.brooklet.database.ReaderPositionEntity?,
    savePosition: (Int, Int) -> Unit,
) {
    var restored by remember(entryId, listState) { mutableStateOf(false) }
    var lastSaved by remember(entryId, listState) { mutableStateOf<Pair<Int, Int>?>(null) }
    val latestSave by androidx.compose.runtime.rememberUpdatedState(savePosition)
    fun checkpoint(save: (Int, Int) -> Unit) {
        if (!restored) return
        val position = listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        if (position != lastSaved) {
            save(position.first, position.second)
            lastSaved = position
        }
    }
    LaunchedEffect(entryId, loadedEntryId, listState) {
        if (loadedEntryId != entryId || restored) return@LaunchedEffect
        val saved = loadPosition()
        val itemCount = snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it > 0 }
        listState.scrollToItem(
            (saved?.firstVisibleBlock ?: 0).coerceIn(0, itemCount - 1),
            (saved?.offsetPx ?: 0).coerceAtLeast(0),
        )
        lastSaved = listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        restored = true
    }
    LaunchedEffect(entryId, listState, restored) {
        if (!restored) return@LaunchedEffect
        snapshotFlow {
            if (listState.isScrollInProgress) null
            else listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        }.collectLatest { position ->
            if (position != null) {
                delay(500)
                checkpoint(latestSave)
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { checkpoint(latestSave) }
    DisposableEffect(entryId, listState) {
        // Capture this article's callback for disposal during next/previous.
        onDispose { checkpoint(savePosition) }
    }
}

/**
 * Mark an unread entry once when it first becomes available to the reader.
 *
 * The live read value must not be a key: "Keep unread" changes it back to
 * false, and keying the effect to that value would immediately mark it read
 * again before the reader leaves composition.
 */
@Composable
internal fun MarkEntryReadOnOpen(
    entryId: Long,
    loadedEntryId: Long?,
    read: Boolean?,
    markRead: suspend () -> Unit,
) {
    LaunchedEffect(entryId, loadedEntryId) {
        if (loadedEntryId == entryId && read == false) markRead()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderTopAppBar(
    entry: com.nedrichards.brooklet.model.Entry,
    onBack: () -> Unit,
    onKeepUnread: () -> Unit,
    onOpenInBrowser: () -> Unit,
    onSave: () -> Unit,
    onSendToKarakeep: () -> Unit,
    onShareUrl: () -> Unit,
    supportsPublicSharing: suspend () -> Boolean,
    onManagePublicLink: () -> Unit,
) {
    var moreActionsOpen by remember(entry.id) { mutableStateOf(false) }
    var canSharePublicly by remember(entry.id, moreActionsOpen) { mutableStateOf(false) }
    LaunchedEffect(entry.id, moreActionsOpen) {
        if (moreActionsOpen) {
            canSharePublicly = try {
                supportsPublicSharing()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        }
    }
    TopAppBar(
        title = { Text(entry.feedTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
        actions = {
            IconButton(onClick = onKeepUnread) { Icon(Icons.Rounded.MarkEmailUnread, "Keep unread") }
            IconButton(onClick = onOpenInBrowser) { Icon(Icons.AutoMirrored.Rounded.OpenInNew, "Open in browser") }
            Box {
                IconButton(onClick = { moreActionsOpen = true }) { Icon(Icons.Rounded.MoreVert, "More article actions") }
                DropdownMenu(expanded = moreActionsOpen, onDismissRequest = { moreActionsOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(if (entry.starred) "Remove from saved" else "Save") },
                        leadingIcon = { Icon(if (entry.starred) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder, null) },
                        trailingIcon = { Text(shortcuts.first { it.command == InputCommand.SAVE }.keys) },
                        onClick = { onSave(); moreActionsOpen = false },
                    )
                    DropdownMenuItem(
                        text = { Text("Send to Karakeep") },
                        leadingIcon = { Icon(Icons.Rounded.CloudUpload, null) },
                        trailingIcon = { Text(shortcuts.first { it.command == InputCommand.KARAKEEP }.keys) },
                        onClick = { onSendToKarakeep(); moreActionsOpen = false },
                    )
                    DropdownMenuItem(
                        text = { Text("Share URL") },
                        leadingIcon = { Icon(Icons.Rounded.Share, null) },
                        trailingIcon = { Text(shortcuts.first { it.command == InputCommand.SHARE }.keys) },
                        onClick = { onShareUrl(); moreActionsOpen = false },
                    )
                    if (canSharePublicly) {
                        DropdownMenuItem(
                            text = { Text("Manage public link") },
                            onClick = { moreActionsOpen = false; onManagePublicLink() },
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun PublicLinkDialog(
    createLink: suspend () -> String,
    revokeLink: suspend () -> Unit,
    onShare: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun updateLink(errorMessage: String, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = errorMessage
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Public Miniflux link") },
        text = {
            Column {
                Text("Anyone with the link can read this article on your Miniflux server. Revoking the link disables it for everyone.")
                message?.let { Text(it, modifier = Modifier.padding(top = 12.dp)) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                updateLink("Could not share the public link.") {
                    onShare(createLink())
                    onDismiss()
                }
            }) { Text("Create or share link") }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = {
                updateLink("Could not revoke the public link.") {
                    revokeLink()
                    message = "Public link revoked."
                }
            }) { Text("Revoke link") }
        },
    )
}

@Composable
private fun DocumentBlockView(block: DocumentBlock, articleUrl: String, online: Boolean) {
    when (block) {
        is DocumentBlock.Heading -> RichArticleText(block.html, block.text, articleUrl, Modifier.semantics { heading() }.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 6.dp), if (block.level <= 2) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge)
        is DocumentBlock.Paragraph -> RichArticleText(block.html, block.text, articleUrl, Modifier.padding(horizontal = 20.dp, vertical = 7.dp), MaterialTheme.typography.bodyLarge)
        is DocumentBlock.Quote -> RichArticleText(
            block.html, block.text, articleUrl,
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)
                .background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.medium)
                .padding(12.dp),
            MaterialTheme.typography.bodyLarge,
        )
        is DocumentBlock.Code -> Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).background(MaterialTheme.colorScheme.surfaceContainer).padding(12.dp)) {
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
            Text(block.text, fontFamily = FontFamily.Monospace)
        }
        is DocumentBlock.ListItem -> Row(Modifier.padding(start = (24 + block.depth.coerceAtMost(12) * 16).dp, end = 24.dp, top = 3.dp, bottom = 3.dp)) { Text(block.ordinal?.let { "$it. " } ?: if (block.ordered) "1. " else "• ", fontWeight = FontWeight.Bold); RichArticleText(block.html, block.text, articleUrl, Modifier.weight(1f), MaterialTheme.typography.bodyLarge) }
        is DocumentBlock.Caption -> RichArticleText(block.html, block.text, articleUrl, Modifier.padding(horizontal = 20.dp, vertical = 4.dp), MaterialTheme.typography.labelMedium)
        is DocumentBlock.Table -> ArticleTable(block, articleUrl)
        is DocumentBlock.Image -> OnlineArticleImage(block, articleUrl, online)
    }
}

@Composable
internal fun RichArticleText(html: String?, fallback: String, articleUrl: String, modifier: Modifier, style: androidx.compose.ui.text.TextStyle) {
    val linkColor = MaterialTheme.colorScheme.primary
    val textKey = remember(html, articleUrl, linkColor) { html?.let { ArticleTextKey(it, articleUrl, linkColor) } }
    var rendered by remember(textKey) { mutableStateOf(textKey?.let(articleTextCache::get)) }
    val plainText = remember(fallback) { AnnotatedString(fallback) }
    LaunchedEffect(textKey) {
        val key = textKey ?: return@LaunchedEffect
        if (rendered != null) return@LaunchedEffect
        rendered = withContext(Dispatchers.Default) {
            articleTextCache.get(key) ?: themeSafeArticleText(key.html, key.articleUrl, key.linkColor)
                .also { articleTextCache.put(key, it) }
        }
    }
    Text(
        text = rendered ?: plainText,
        style = style,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = modifier,
    )
}

/**
 * Retains only the inline structure Brooklet intentionally supports. Feed HTML
 * is not allowed to choose foreground/background colours because those values
 * commonly assume a white page and become unreadable in the app's dark theme.
 */
internal fun themeSafeArticleText(
    html: String,
    articleUrl: String? = null,
    linkColor: Color = Color.Unspecified,
): AnnotatedString = AnnotatedString.fromHtml(
    htmlString = sanitiseInlineArticleHtml(html, articleUrl),
    linkStyles = TextLinkStyles(
        style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
    )
)

internal fun sanitiseInlineArticleHtml(html: String, articleUrl: String? = null): String =
    com.nedrichards.brooklet.model.HtmlDocumentParser.inlineHtml(html, articleUrl)

@Composable
private fun OnlineArticleImage(block: DocumentBlock.Image, articleUrl: String, online: Boolean) {
    val resolvedUrl = remember(block.url, articleUrl) { resolveImageUrl(articleUrl, block.url) }
    var bitmap by remember(resolvedUrl) { mutableStateOf(resolvedUrl?.let(articleImageCache::get)) }
    var loading by remember(resolvedUrl) { mutableStateOf(false) }
    var failed by remember(resolvedUrl) { mutableStateOf(false) }
    var retry by remember(resolvedUrl) { mutableIntStateOf(0) }
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("article-image")) {
        val density = LocalDensity.current
        val targetSizePx = remember(maxWidth, density) {
            with(density) { maxWidth.roundToPx() }.coerceIn(720, 1600)
        }

        LaunchedEffect(resolvedUrl, online, targetSizePx, retry) {
            loading = false
            if (resolvedUrl == null || !online || bitmap != null) return@LaunchedEffect
            loading = true
            failed = false
            bitmap = try {
                imageLoads.withPermit {
                    articleImageCache.get(resolvedUrl) ?: run {
                        val bytes = articleImages.load(resolvedUrl)
                        withContext(Dispatchers.Default) { decodeSampledImage(bytes, targetSizePx) }
                            ?.also { articleImageCache.put(resolvedUrl, it) }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            failed = bitmap == null
            loading = false
        }

        val loaded = bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded,
                contentDescription = block.description,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)
                    .aspectRatio((loaded.width.toFloat() / loaded.height.coerceAtLeast(1)).coerceAtLeast(0.7f))
                    .clip(RoundedCornerShape(14.dp)),
                contentScale = ContentScale.Fit,
            )
        } else {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)
                    .clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Icon(Icons.Rounded.Image, null, Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                val status = when {
                    resolvedUrl == null -> "Image unavailable"
                    !online -> "Image available online"
                    failed -> "Image unavailable"
                    else -> "Loading image…"
                }
                Text(
                    block.description?.takeIf(String::isNotBlank) ?: status,
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (failed && online && resolvedUrl != null) {
                    IconButton(onClick = { retry++ }) {
                        Icon(Icons.Rounded.Refresh, "Retry image")
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberOnlineState(): Boolean {
    val context = LocalContext.current
    return produceState(initialValue = remember(context) { context.isOnline() }, context) {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { value = context.isOnline() }
            override fun onLost(network: Network) { value = context.isOnline() }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { value = context.isOnline() }
        }
        manager.registerDefaultNetworkCallback(callback)
        try {
            awaitCancellation()
        } finally {
            manager.unregisterNetworkCallback(callback)
        }
    }.value
}

private fun Context.isOnline(): Boolean {
    val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

private fun resolveImageUrl(articleUrl: String, imageUrl: String): String? =
    webUrl(imageUrl, articleUrl)?.takeIf { it.startsWith("https://") }

private fun decodeSampledImage(bytes: ByteArray, targetSizePx: Int): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / sample > targetSizePx || bounds.outHeight / sample > targetSizePx) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
}

internal suspend fun queueBookmark(context: Context, repository: EntryRepository, entry: com.nedrichards.brooklet.model.Entry) {
    val message = if (repository.sendToKarakeep(entry)) "Queued for Karakeep" else "This article has no valid web link."
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

internal fun openArticleInBrowser(context: Context, entry: com.nedrichards.brooklet.model.Entry) =
    launchWebAction(context, entry.url, share = false)

internal fun shareArticle(context: Context, entry: com.nedrichards.brooklet.model.Entry) = shareUrl(context, entry.url)

private fun shareUrl(context: Context, url: String) = launchWebAction(context, url, share = true)

private fun launchWebAction(context: Context, url: String, share: Boolean) {
    val link = webUrl(url)
    if (link == null) {
        Toast.makeText(context, "This article has no valid web link.", Toast.LENGTH_SHORT).show()
        return
    }
    val intent = if (share) Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link), null,
    ) else Intent(Intent.ACTION_VIEW, link.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No app is available for this link.", Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(context, "Could not open this link.", Toast.LENGTH_SHORT).show()
    }
}
