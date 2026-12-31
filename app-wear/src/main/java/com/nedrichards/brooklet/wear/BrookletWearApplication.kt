package com.nedrichards.brooklet.wear

import android.app.Application
import com.nedrichards.brooklet.wear.data.WearDatabase
import com.nedrichards.brooklet.wear.data.WearTokenCipher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class BrookletWearApplication : Application() {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val database by lazy { WearDatabase.getInstance(this) }
    val scheduler by lazy { WearSyncScheduler(this) }
    val repository by lazy { WearRepository(database.dao(), scheduler) }
    val provisioning by lazy { WatchProvisioningManager(this) }

    override fun onCreate() {
        super.onCreate()
        applicationScope.launch {
            val dao = database.dao()
            if (dao.account() != null) {
                scheduler.ensurePeriodic()
                if (dao.pendingMutations().readyForDelivery().isNotEmpty()) scheduler.recoverActionDelivery()
                if (dao.pendingKarakeep().isNotEmpty()) scheduler.enqueueIntegration(recover = true)
            }
        }
    }

    suspend fun disconnectAndDeleteWatchData() = withContext(NonCancellable + Dispatchers.IO) {
        provisioning.disconnect {
            scheduler.cancelAllAndAwait()
            WearSyncCoordinator.changeAccount {
                database.dao().disconnectAndDeleteAll()
                WearTokenCipher().deleteKey()
            }
            scheduler.requestTileUpdate()
        }
    }

    fun saveReaderPosition(entryId: Long, anchorItemIndex: Int, anchorItemScrollOffset: Int) {
        applicationScope.launch {
            repository.saveReaderPosition(entryId, anchorItemIndex, anchorItemScrollOffset)
        }
    }
}
