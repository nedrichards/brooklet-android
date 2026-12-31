package com.nedrichards.brooklet.wear

import android.content.Intent
import androidx.core.app.TaskStackBuilder
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders
import androidx.wear.protolayout.DimensionBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** A Room-only Tile provider: rendering never starts sync or any network request. */
class BrookletInboxTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        if (requestParams.currentState.lastClickableId == "inbox") {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        requestParams.currentState.lastClickableId
            .takeIf { it.startsWith(ENTRY_CLICK_PREFIX) }
            ?.removePrefix(ENTRY_CLICK_PREFIX)
            ?.toLongOrNull()
            ?.takeIf { it > 0 }
            ?.let(::openEntry)
        return CallbackToFutureAdapter.getFuture { completer ->
            scope.launch {
                val dao = (applicationContext as BrookletWearApplication).database.dao()
                val connected = dao.account() != null
                val entries = if (connected) dao.inboxSnapshot(2) else emptyList()
                completer.set(tile(connected, if (connected) dao.unreadCount() else 0, entries.map { it.id to it.title }))
            }
            "Brooklet cached inbox Tile"
        }
    }

    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        CallbackToFutureAdapter.getFuture { completer ->
            completer.set(ResourceBuilders.Resources.Builder().setVersion(RESOURCES_VERSION).build())
            "Brooklet Tile resources"
        }

    private fun tile(connected: Boolean, visibleCount: Int, headlines: List<Pair<Long, String>>): TileBuilders.Tile {
        val column = LayoutElementBuilders.Column.Builder()
            .setWidth(DimensionBuilders.expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(text(if (connected) resources.getQuantityString(R.plurals.unread, visibleCount, visibleCount)
                else getString(R.string.app_name), 13f, null))
        if (headlines.isEmpty()) {
            if (connected) column.addContent(text(getString(R.string.no_cache), 13f, null))
        } else {
            headlines.forEach { (id, title) ->
                column.addContent(target(title, "$ENTRY_CLICK_PREFIX$id", 136f))
                column.addContent(LayoutElementBuilders.Spacer.Builder().setHeight(DimensionBuilders.dp(3f)).build())
            }
        }
        column.addContent(target(getString(if (connected) R.string.inbox else R.string.setup_short), "inbox", 94f))
        val root = LayoutElementBuilders.Box.Builder().setWidth(DimensionBuilders.expand())
            .setHeight(DimensionBuilders.expand()).addContent(column.build()).build()
        val layout = LayoutElementBuilders.Layout.Builder().setRoot(root).build()
        val timeline = TimelineBuilders.Timeline.Builder()
            .addTimelineEntry(TimelineBuilders.TimelineEntry.Builder().setLayout(layout).build())
            .build()
        return TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES_VERSION)
            .setFreshnessIntervalMillis(30 * 60 * 1000L)
            .setTileTimeline(timeline)
            .build()
    }

    private fun target(value: String, id: String, width: Float): LayoutElementBuilders.Box {
        val click = ModifiersBuilders.Clickable.Builder().setId(id)
            .setOnClick(ActionBuilders.LoadAction.Builder().build()).build()
        val surface = ModifiersBuilders.Background.Builder()
            .setCorner(ModifiersBuilders.Corner.Builder().setRadius(DimensionBuilders.dp(18f)).build())
            .setColor(ColorBuilders.argb(if (id == "inbox") 0xff1e4944.toInt() else 0xff222729.toInt()))
            .build()
        val modifiers = ModifiersBuilders.Modifiers.Builder().setClickable(click)
            .setBackground(surface)
            .setPadding(ModifiersBuilders.Padding.Builder().setAll(DimensionBuilders.dp(4f)).build())
            .build()
        return LayoutElementBuilders.Box.Builder().setWidth(DimensionBuilders.dp(width))
            .setHeight(DimensionBuilders.dp(46f)).setModifiers(modifiers)
            .addContent(text(value, 13f, id)).build()
    }

    private fun text(value: String, size: Float, clickId: String?): LayoutElementBuilders.Text {
        return LayoutElementBuilders.Text.Builder()
            .setText(value)
            .setMaxLines(if (clickId == "inbox") 1 else 2)
            .setOverflow(LayoutElementBuilders.TEXT_OVERFLOW_ELLIPSIZE)
            .setFontStyle(LayoutElementBuilders.FontStyle.Builder().setSize(DimensionBuilders.sp(size)).build())
            .setMultilineAlignment(LayoutElementBuilders.TEXT_ALIGN_CENTER)
            .build()
    }

    private fun openEntry(entryId: Long) {
        TaskStackBuilder.create(this).addNextIntentWithParentStack(
            Intent(this, TileReaderActivity::class.java).putExtra(TileReaderActivity.EXTRA_ENTRY_ID, entryId)
        ).startActivities()
    }

    companion object {
        private const val RESOURCES_VERSION = "1"
        private const val ENTRY_CLICK_PREFIX = "entry-"
    }
}
