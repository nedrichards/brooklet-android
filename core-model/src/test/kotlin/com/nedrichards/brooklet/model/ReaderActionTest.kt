package com.nedrichards.brooklet.model

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderActionTest {
    @Test fun leavingReaderFinishesWriteWithoutNavigatingAgain() = runBlocking {
        val reader = Job()
        val release = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        CoroutineScope(coroutineContext + reader).launchReaderAction(
            onFailure = { events += "failure" },
            onSuccess = { events += "navigate" },
        ) {
            events += "started"
            release.await()
            events += "committed"
        }
        reader.cancel()
        release.complete(Unit)
        withTimeout(5_000) { reader.join() }
        assertEquals(listOf("started", "committed"), events)
    }

    @Test fun failedWriteOnlyReportsFailure() = runBlocking {
        val events = mutableListOf<String>()
        launchReaderAction(
            onFailure = { events += "failure" },
            onSuccess = { events += "navigate" },
        ) { error("Room unavailable") }
        assertEquals(listOf("failure"), events)
    }
}
