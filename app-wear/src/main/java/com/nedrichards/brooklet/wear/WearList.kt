package com.nedrichards.brooklet.wear

import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnState
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

// Avoid constructing and measuring a throwaway transforming list while Room loads.
@Composable
internal fun WatchLoading(label: Int) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(stringResource(label), modifier = Modifier.fillMaxWidth(.78f), textAlign = TextAlign.Center)
    }
}

internal data class EdgeAction(val label: String, val onClick: () -> Unit)

@Composable
internal fun WearList(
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
    // Keep the native clock at the start. Once the list moves, the first
    // visible text can occupy the same arc, especially with large fonts.
    val clock: @Composable () -> Unit = { if (!state.canScrollBackward) TimeText() }
    if (edgeAction == null) {
        ScreenScaffold(scrollState = state, timeText = clock, content = list)
    } else {
        ScreenScaffold(
            scrollState = state,
            timeText = clock,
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
