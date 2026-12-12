package com.nedrichards.brooklet

import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.Role
import com.nedrichards.brooklet.designsystem.BrookletInlineError
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nedrichards.brooklet.database.KarakeepConfigEntity
import com.nedrichards.brooklet.database.StoragePolicyEntity
import com.nedrichards.brooklet.database.TokenCipher
import com.nedrichards.brooklet.designsystem.BrookletActionRow
import com.nedrichards.brooklet.designsystem.BrookletSection
import com.nedrichards.brooklet.designsystem.BrookletSpacing
import com.nedrichards.brooklet.designsystem.BrookletWidths
import com.nedrichards.brooklet.sync.SyncActivity
import com.nedrichards.brooklet.sync.SyncActivityState
import com.nedrichards.brooklet.sync.WorkManagerSyncScheduler
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import com.nedrichards.brooklet.network.isValidKarakeepEndpoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(
    application: BrookletApplication,
    accountId: Long,
    padding: PaddingValues,
    dao: com.nedrichards.brooklet.database.BrookletDao,
    onMessage: (String) -> Unit,
) {
    val accountFlow = remember(dao) { dao.observeAccount() }
    val syncFlow = remember(accountId, dao) { dao.observeSyncState(accountId) }
    val cursorFlow = remember(accountId, dao) { dao.observeCursor(accountId) }
    val pendingReadFlow = remember(accountId, dao) { dao.observePendingReadMutationCount(accountId) }
    val pendingStarFlow = remember(accountId, dao) { dao.observePendingStarMutationCount(accountId) }
    val pendingKarakeepFlow = remember(accountId, dao) { dao.observePendingKarakeepCount(accountId) }
    val account by accountFlow.collectAsStateWithLifecycle(initialValue = null)
    val sync by syncFlow.collectAsStateWithLifecycle(initialValue = null)
    val cursor by cursorFlow.collectAsStateWithLifecycle(initialValue = null)
    val pendingRead by pendingReadFlow.collectAsStateWithLifecycle(initialValue = 0)
    val pendingStar by pendingStarFlow.collectAsStateWithLifecycle(initialValue = 0)
    val pendingKarakeep by pendingKarakeepFlow.collectAsStateWithLifecycle(initialValue = 0)
    val syncActivity by application.scheduler.activity.collectAsStateWithLifecycle(initialValue = SyncActivity())
    var storedConfig by remember(accountId) { mutableStateOf<KarakeepConfigEntity?>(null) }
    var ready by remember(accountId) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var settingsError by remember { mutableStateOf<String?>(null) }
    var route by remember { mutableStateOf("MINIFLUX") }
    var endpoint by remember { mutableStateOf("") }
    var apiKey by remember { mutableStateOf("") }
    var retention by remember { mutableStateOf<Int?>(30) }
    var disconnecting by remember { mutableStateOf(false) }
    var disconnectConfirmation by remember { mutableStateOf(false) }
    val apiKeyFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val pendingWear by application.wearProvisioning.pending.collectAsStateWithLifecycle()
    val syncStatus = syncSummary(syncActivity, sync?.phase, sync?.processed ?: 0, sync?.total ?: 0, sync?.error)
    val pendingActions = pendingRead + pendingStar + pendingKarakeep
    val accountStatus = when {
        syncActivity.state != SyncActivityState.IDLE || sync?.phase == "ERROR" -> syncStatus
        pendingActions > 0 -> "$pendingActions ${if (pendingActions == 1) "action" else "actions"} awaiting delivery"
        else -> null
    }

    LaunchedEffect(accountId) {
        dao.karakeepConfig(accountId)?.let {
            storedConfig = it
            route = it.preferredRoute
            endpoint = it.directEndpoint.orEmpty()
        }
        dao.storagePolicy(accountId)?.let { policy ->
            // A stored null means "indefinitely"; only a missing policy uses
            // the 30-day default.
            retention = policy.retainReadDays
        }
        ready = true
    }

    Box(Modifier.fillMaxSize().padding(padding)) {
        Column(
            Modifier.widthIn(max = BrookletWidths.settings).fillMaxWidth().align(Alignment.TopCenter)
                .verticalScroll(rememberScrollState()).padding(BrookletSpacing.screenCompact),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            BrookletSection("Account") {
                Text(account?.username.orEmpty(), style = MaterialTheme.typography.titleMedium)
                Text(
                    "${account?.serverUrl.orEmpty()} · Miniflux ${account?.serverVersion.orEmpty()}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                accountStatus?.let { status ->
                    Text(
                        status,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (syncActivity.state == SyncActivityState.RETRYING || syncActivity.state == SyncActivityState.IDLE && sync?.phase == "ERROR") {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                BrookletActionRow {
                    FilledTonalButton(
                        onClick = if (syncActivity.cancellable && syncActivity.isActive) {
                            application.scheduler::cancelImmediate
                        } else {
                            application.scheduler::enqueueUserSync
                        },
                        enabled = syncActivity.state != SyncActivityState.RUNNING || syncActivity.cancellable,
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) { Text(if (syncActivity.cancellable && syncActivity.isActive) "Stop sync" else "Sync now") }
                    OutlinedButton(
                        enabled = !disconnecting && !saving,
                        onClick = { disconnectConfirmation = true },
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) { Text("Disconnect account") }
                }
            }

            if (ready) {
                BrookletSection(
                    title = "Send to Karakeep",
                    supportingText = "Choose how Brooklet delivers articles. This never changes their read or starred state.",
                ) {
                    Column(Modifier.selectableGroup()) {
                        Choice("Through Miniflux", route == "MINIFLUX", !saving) {
                            route = "MINIFLUX"
                            settingsError = null
                        }
                        Choice("Direct from this device", route == "DIRECT", !saving) { route = "DIRECT" }
                    }
                    if (route == "MINIFLUX") {
                        Text(
                            "Uses the save integration configured in Miniflux. Private-network delivery may require INTEGRATION_ALLOW_PRIVATE_NETWORKS=1 on the Miniflux server.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        OutlinedTextField(
                            endpoint,
                            { endpoint = it; settingsError = null },
                            Modifier.keyboardEditing().fillMaxWidth(),
                            enabled = !saving,
                            label = { Text("HTTPS bookmarks endpoint") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                            keyboardActions = KeyboardActions(onNext = { apiKeyFocus.requestFocus() }),
                            singleLine = true,
                        )
                        OutlinedTextField(
                            apiKey,
                            { apiKey = it; settingsError = null },
                            Modifier.keyboardEditing().fillMaxWidth().focusRequester(apiKeyFocus),
                            enabled = !saving,
                            label = { Text("API key") },
                            supportingText = {
                                Text(if (storedConfig.canReuseKey(endpoint)) "Leave blank to keep the saved key."
                                    else "Enter a key for this endpoint.")
                            },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                            singleLine = true,
                        )
                    }
                }

                BrookletSection(
                    title = "Offline storage",
                    supportingText = "Unread, starred, recently opened, and pending articles are always protected.",
                ) {
                    Column(Modifier.selectableGroup()) {
                        listOf(7, 30, 90).forEach { days ->
                            Choice("Keep read articles for $days days", retention == days, !saving) { retention = days }
                        }
                        Choice("Keep read articles indefinitely", retention == null, !saving) { retention = null }
                    }
                    Text("Article images are loaded from the network and never stored on disk.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                settingsError?.let { BrookletInlineError(it) }
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !saving,
                    onClick = {
                        focusManager.clearFocus()
                        val old = storedConfig
                        val direct = route == "DIRECT"
                        val url = endpoint.trim()
                        val key = apiKey.trim()
                        settingsError = when {
                            direct && !isValidKarakeepEndpoint(url) ->
                                "Enter an HTTPS endpoint without credentials, a query or a fragment."
                            direct && key.isEmpty() && !old.canReuseKey(url) ->
                                "Enter an API key for this endpoint."
                            else -> null
                        }
                        if (settingsError != null || saving) return@Button
                        val policy = StoragePolicyEntity(accountId, retention)
                        val config = KarakeepConfigEntity(
                            accountId, route, true, if (direct) url else old?.directEndpoint,
                            old?.directKeyCiphertext, old?.directKeyIv,
                        )
                        saving = true
                        scope.launch {
                            try {
                                val updated = if (direct && key.isNotEmpty()) {
                                    val encrypted = withContext(Dispatchers.IO) { TokenCipher().encrypt(key) }
                                    config.copy(directKeyCiphertext = encrypted.ciphertext, directKeyIv = encrypted.iv)
                                } else config
                                dao.saveSettings(updated, policy)
                                storedConfig = updated
                                endpoint = updated.directEndpoint.orEmpty()
                                apiKey = ""
                                onMessage("Karakeep and storage settings saved")
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                settingsError = "Could not save settings. Try again."
                            } finally {
                                saving = false
                            }
                        }
                    },
                ) { Text(if (saving) "Saving…" else "Save Karakeep and storage settings") }
            }

            BrookletSection(
                title = "Set up a watch",
                supportingText = "Watch setup is separate from the settings above. Brooklet sends your Miniflux credentials only after you approve a request.",
            ) {
                if (pendingWear.isEmpty()) {
                    Text(
                        "Open Brooklet on your paired watch. It will contact this phone automatically, then appear here for approval.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    pendingWear.forEach { watch ->
                        Text(watch.displayName, style = MaterialTheme.typography.titleSmall)
                        Text(watch.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (watch.status == "Waiting for confirmation") {
                            FilledTonalButton(onClick = {
                                scope.launch {
                                    runCatching { application.wearProvisioning.provision(watch.nodeId) }
                                        .onFailure { onMessage("Watch setup failed. Request setup again on your watch.") }
                                }
                            }) { Text("Approve and replace watch setup") }
                        }
                    }
                }
            }

            BrookletSection("Diagnostics") {
                Text("Database available", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Remote data refreshed · ${diagnosticTimestamp(cursor?.lastSuccessfulSyncAt)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "Sync worker · $syncStatus${diagnosticTimestamp(sync?.updatedAt, prefix = " · ")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("Pending read/unread actions · $pendingRead", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Pending save/unsave actions · $pendingStar", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Pending Karakeep deliveries · $pendingKarakeep", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    "Actions normally leave these queues after the ${WorkManagerSyncScheduler.ACTION_DEBOUNCE_SECONDS}-second debounce and server acknowledgement.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("Token and article-body logging disabled", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    if (disconnectConfirmation) {
        AlertDialog(
            onDismissRequest = { disconnectConfirmation = false },
            title = { Text("Disconnect account and delete local data?") },
            text = {
                Text(
                    "Brooklet will delete this account and all of its offline data from this device, including cached articles, reading state, queued actions, Karakeep settings, and locally stored credentials.\n\nYour Miniflux and Karakeep servers will not be changed. No articles, feeds, reading state, or bookmarks will be deleted from either server.",
                )
            },
            confirmButton = {
                Button(onClick = {
                    disconnectConfirmation = false
                    disconnecting = true
                    scope.launch {
                        try {
                            application.disconnectAccountAndDeleteLocalData(accountId)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            onMessage("Could not finish removing the account. Try again.")
                        } finally {
                            disconnecting = false
                        }
                    }
                }) { Text("Delete local data") }
            },
            dismissButton = { TextButton(onClick = { disconnectConfirmation = false }) { Text("Cancel") } },
        )
    }
}

internal fun KarakeepConfigEntity?.canReuseKey(endpoint: String): Boolean =
    this != null && directEndpoint?.trim() == endpoint.trim() &&
        directKeyCiphertext != null && directKeyIv != null

internal fun syncSummary(
    activity: SyncActivity,
    phase: String?,
    processed: Int,
    total: Int,
    error: String?,
): String = when (activity.state) {
    SyncActivityState.RUNNING -> if (phase == "PULLING_ENTRIES" && total > 0) {
        "Caching $processed of $total articles"
    } else {
        when (phase) {
            "CONNECTING" -> "Connecting to Miniflux"
            "REFRESHING_FEEDS" -> "Refreshing feeds"
            "PUSHING_ACTIONS" -> "Sending queued actions"
            "PULLING_FEEDS" -> "Syncing feeds"
            "PRUNING" -> "Tidying offline storage"
            else -> "Syncing"
        }
    }
    SyncActivityState.QUEUED -> "Waiting for a network connection"
    SyncActivityState.RETRYING -> "Waiting to retry${error?.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()}"
    SyncActivityState.IDLE -> when (phase) {
        "COMPLETE" -> "Completed"
        "ERROR" -> "Last sync failed${error?.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()}"
        null, "QUEUED" -> "Sync idle"
        else -> "Sync paused"
    }
}

internal fun diagnosticTimestamp(
    epochMillis: Long?,
    prefix: String = "",
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String {
    if (epochMillis == null) return if (prefix.isEmpty()) "Never" else ""
    val formatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withLocale(locale)
    return prefix + formatter.format(Instant.ofEpochMilli(epochMillis).atZone(zoneId))
}

@Composable
private fun Choice(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
    verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(selected, onClick = null, enabled = enabled, modifier = Modifier.padding(end = 12.dp))
    Text(label, style = MaterialTheme.typography.bodyMedium)
}
