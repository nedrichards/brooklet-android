package com.nedrichards.brooklet.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Finish an accepted local write across navigation. Never use for network requests. */
fun CoroutineScope.launchReaderAction(
    onFailure: () -> Unit,
    onSuccess: () -> Unit = {},
    write: suspend () -> Unit,
) {
    launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            withContext(NonCancellable) { write() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            onFailure()
            return@launch
        }
        if (isActive) onSuccess()
    }
}
