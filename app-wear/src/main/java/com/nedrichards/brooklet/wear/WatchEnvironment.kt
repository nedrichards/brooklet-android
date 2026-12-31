package com.nedrichards.brooklet.wear

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow

internal val LocalWatchTime = compositionLocalOf { System.currentTimeMillis() }

internal fun watchMinutes() = flow {
    while (true) {
        val now = System.currentTimeMillis()
        emit(now)
        delay(60_000 - now % 60_000)
    }
}

internal fun Context.networkAvailable() = callbackFlow {
    val manager = checkNotNull(getSystemService(ConnectivityManager::class.java))
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { trySend(true) }
        override fun onLost(network: Network) { trySend(false) }
    }
    manager.registerDefaultNetworkCallback(callback)
    trySend(manager.activeNetwork != null)
    awaitClose { manager.unregisterNetworkCallback(callback) }
}.distinctUntilChanged()

internal enum class WatchRefresh(val label: Int) {
    Idle(R.string.sync_now), Queued(R.string.queued), Running(R.string.syncing)
}

internal fun refreshState(work: List<WorkInfo>): WatchRefresh = when {
    work.any { it.state == WorkInfo.State.RUNNING && WatchWorkIntent.ACTION_DELIVERY.name !in it.tags } ->
        WatchRefresh.Running
    work.any { !it.state.isFinished && WatchWorkIntent.USER_SYNC.name in it.tags } ->
        WatchRefresh.Queued
    else -> WatchRefresh.Idle
}

@Composable
internal fun rememberWatchRefresh(app: BrookletWearApplication): WatchRefresh {
    val work by remember(app) { app.scheduler.syncWork }.collectAsStateWithLifecycle(initialValue = emptyList())
    return refreshState(work)
}
