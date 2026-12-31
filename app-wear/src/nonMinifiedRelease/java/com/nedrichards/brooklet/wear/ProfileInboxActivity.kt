package com.nedrichards.brooklet.wear

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.MaterialTheme
import com.nedrichards.brooklet.model.WatchDocumentNormalizer
import com.nedrichards.brooklet.wear.data.WearEntryEntity
import com.nedrichards.brooklet.wear.data.WearReaderPositionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Synthetic, account-free inbox in the profile producer APK only. */
class ProfileInboxActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        check(packageName == "com.nedrichards.brooklet.profile")
        val app = application as BrookletWearApplication
        setContent {
            var ready by remember { mutableStateOf(false) }
            LaunchedEffect(app) {
                withContext(Dispatchers.IO) {
                    val dao = app.database.dao()
                    check(dao.account() == null)
                    // Offline sync requests from the previous iteration must not disable Sync now.
                    app.scheduler.cancelAllAndAwait()
                    val now = System.currentTimeMillis()
                    val body = WatchDocumentNormalizer.normalize(
                        "<p>Field notes</p>" + "<p>At dawn the river was quiet.</p>".repeat(10),
                    )
                    dao.upsertEntries((1L..24L).map { id ->
                        WearEntryEntity(id, 1, "Journal", "Story $id", "https://example.invalid/$id",
                            null, now - id * 60_000, now, body.blocksJson, body.byteSize, false,
                            null, false, false, 1, null)
                    })
                    // Each collection iteration starts at the beginning of the same article.
                    dao.upsertReaderPosition(WearReaderPositionEntity(1, -1, 0, now))
                }
                ready = true
            }
            if (ready) MaterialTheme { AppScaffold { WatchNavigation(app) } }
        }
    }
}
