package com.nedrichards.brooklet

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nedrichards.brooklet.model.DeliveryState
import com.nedrichards.brooklet.model.Entry
import java.util.concurrent.TimeUnit

@Composable
internal fun HeadlineMetadata(entry: Entry, saved: Boolean) {
    val failed = saved && entry.deliveryState == DeliveryState.NEEDS_ATTENTION
    ProvideTextStyle(MaterialTheme.typography.labelMedium) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
            Row(Modifier.fillMaxWidth().padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                SourceLine(
                    entry.feedTitle, age(entry.publishedAt), if (saved) null else entry.author,
                    Modifier.weight(1f),
                )
                Text("${entry.readingMinutes} min", Modifier.padding(start = 8.dp), maxLines = 1)
                if (saved && !failed) {
                    val (icon, label) = when (entry.deliveryState) {
                        DeliveryState.SAVED -> Icons.Rounded.CloudDone to "Saved to Karakeep"
                        DeliveryState.QUEUED -> Icons.Rounded.CloudUpload to "Queued for Karakeep"
                        DeliveryState.SENDING -> Icons.Rounded.CloudUpload to "Sending to Karakeep"
                        else -> Icons.Rounded.Bookmark to "Starred"
                    }
                    Icon(icon, label, Modifier.padding(start = 8.dp).size(16.dp))
                }
            }
        }
        if (failed) {
            val error = MaterialTheme.colorScheme.error
            Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.ErrorOutline, null, Modifier.padding(end = 4.dp).size(16.dp), tint = error)
                Text("Couldn’t send to Karakeep", color = error)
            }
        }
    }
}

@Composable
private fun SourceLine(feed: String, age: String, author: String?, modifier: Modifier) {
    // Reserve the age, then give the publication first claim on the remaining width.
    // One extra pixel distinguishes an overflowing byline from an exact fit.
    Layout(modifier = modifier, content = {
        Text(feed, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(if (feed.isBlank()) age else " · $age", maxLines = 1)
        if (!author.isNullOrBlank()) Text(" · $author", maxLines = 1, softWrap = false)
    }) { children, constraints ->
        val loose = constraints.copy(minWidth = 0)
        val time = children[1].measure(loose)
        val source = children[0].measure(loose.copy(maxWidth = loose.maxWidth - time.width))
        val used = source.width + time.width
        val byline = children.getOrNull(2)?.measure(loose.copy(maxWidth = loose.maxWidth - used + 1))
            ?.takeIf { it.width <= loose.maxWidth - used }
        layout(constraints.maxWidth, maxOf(time.height, source.height, byline?.height ?: 0)) {
            source.placeRelative(0, 0)
            time.placeRelative(source.width, 0)
            byline?.placeRelative(used, 0)
        }
    }
}

private fun age(publishedAt: Long): String {
    val minutes = TimeUnit.MILLISECONDS.toMinutes((System.currentTimeMillis() - publishedAt).coerceAtLeast(0))
    return when { minutes < 60 -> "${minutes.coerceAtLeast(1)}m"; minutes < 1440 -> "${minutes / 60}h"; else -> "${minutes / 1440}d" }
}
