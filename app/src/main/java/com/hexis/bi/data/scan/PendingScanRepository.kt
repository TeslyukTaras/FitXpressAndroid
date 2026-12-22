package com.hexis.bi.data.scan

import android.os.SystemClock
import androidx.annotation.StringRes
import com.google.firebase.auth.FirebaseAuth
import com.hexis.bi.R
import com.hexis.bi.data.notification.NotificationInboxRepository
import com.hexis.bi.data.reminder.ScanReminderScheduler
import com.hexis.bi.data.scan.api.MeasurementResponse
import com.hexis.bi.data.telemetry.ScanFailureReason
import com.hexis.bi.data.telemetry.Telemetry
import com.hexis.bi.utils.constants.ScanFlowConstants
import com.hexis.bi.utils.formatAsScanDocId
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

class PendingScanRepository internal constructor(
    private val store: PendingScanStore,
    private val auth: FirebaseAuth,
    private val threeDLookRepository: ThreeDLookRepository,
    private val scanHistoryRepository: ScanHistoryRepository,
    private val scanReminderScheduler: ScanReminderScheduler,
    private val notificationInbox: NotificationInboxRepository,
    private val telemetry: Telemetry,
    private val scope: CoroutineScope,
) {
    private val claimed: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val retryNotBefore = ConcurrentHashMap<String, Long>()
    private val saveRejections = ConcurrentHashMap<String, Int>()
    private val retryJobs = ConcurrentHashMap<String, Job>()

    @Volatile
    private var isPaused = false

    @Volatile
    private var heldUntil = 0L

    @Volatile
    private var hasCancelledUpload = false

    val currentUserId: String? get() = auth.currentUser?.uid

    fun launchScan(block: suspend CoroutineScope.() -> Unit) = scope.launch(Dispatchers.Main.immediate, block = block)

    suspend fun track(measurementId: String, startedAtMillis: Long): PendingScan {
        val userId = auth.currentUser?.uid ?: error("Not authenticated")
        claimed += measurementId
        attemptLocally("find") { store.find(measurementId) }
            ?.takeIf { it.userId == userId }
            ?.let { return it }
        val scan = PendingScan(
            measurementId = measurementId,
            userId = userId,
            startedAtMillis = startedAtMillis,
            documentId = Date(startedAtMillis).formatAsScanDocId(),
        )
        attemptLocally("track") { store.add(scan) }
        return scan
    }

    suspend fun complete(scan: PendingScan, response: MeasurementResponse): Result<String> {
        val isFirstScan = !scan.isSaved && withTimeoutOrNull(ScanFlowConstants.FIRST_SCAN_CHECK_TIMEOUT_MS) {
            scanHistoryRepository.getLatestScan()
        }?.let { it.isSuccess && it.getOrNull() == null } == true
        return scanHistoryRepository.saveScan(response, scan).map { saved ->
            if (saved.commit.isSuccessful) {
                discard(scan.measurementId)
            } else {
                attemptLocally("mark saved") { store.add(scan.copy(isSaved = true)) }
                removeOnceCommitted(scan, saved)
            }
            if (!scan.isSaved) {
                telemetry.scanCompleted()
                if (isFirstScan) telemetry.firstScanCompleted()
                scanReminderScheduler.onNotificationSettingsOrScanChanged()
            }
            saved.id
        }
    }

    private fun removeOnceCommitted(scan: PendingScan, saved: SavedScan) {
        scope.launch {
            try {
                saved.commit.await()
                discard(scan.measurementId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "A queued scan was rejected")
                onSaveRejected(scan)
            }
        }
    }

    fun pause() {
        isPaused = true
        hasCancelledUpload = false
        cancelActive()
    }

    fun onUploadCancelled() {
        hasCancelledUpload = true
    }

    fun unpause(holdMs: Long = 0L) {
        heldUntil = SystemClock.elapsedRealtime() + holdMs
        isPaused = false
        if (hasCancelledUpload && auth.currentUser != null) scope.launch { notifyScanFailed() }
        hasCancelledUpload = false
        scope.launch {
            delay(holdMs)
            resumeUnfinished()
        }
    }

    fun cancelActive() {
        scope.coroutineContext.cancelChildren()
        claimed.clear()
        retryNotBefore.clear()
        retryJobs.clear()
    }

    suspend fun forgetAccount(userId: String) = store.removeAllFor(userId)

    suspend fun notifyScanFailed() =
        notify(R.string.notif_body_scan_failed_title, R.string.notif_body_scan_failed_body)

    suspend fun notifyScanBlocked() =
        notify(R.string.notif_body_scan_failed_title, R.string.notif_body_scan_blocked_body)

    suspend fun discard(measurementId: String) {
        retryNotBefore -= measurementId
        saveRejections -= measurementId
        retryJobs.remove(measurementId)?.cancel()
        attemptLocally("discard") { store.remove(measurementId) }
    }

    fun release(measurementId: String) {
        claimed -= measurementId
    }

    suspend fun notifyScanReady() =
        notify(R.string.notif_body_scan_done_title, R.string.notif_body_scan_done_body)

    private suspend fun notify(@StringRes titleRes: Int, @StringRes bodyRes: Int) {
        attemptLocally("notify") { notificationInbox.appendInbox(titleRes, bodyRes) }
    }

    fun resumeUnfinished() {
        if (isPaused || SystemClock.elapsedRealtime() < heldUntil) return
        scope.launch {
            val userId = auth.currentUser?.uid ?: return@launch
            store.all().filter { it.userId == userId && isDue(it) }.forEach { scan ->
                launch { recoverIfUnclaimed(scan.measurementId) }
            }
        }
    }

    private fun isDue(scan: PendingScan): Boolean =
        SystemClock.elapsedRealtime() >= (retryNotBefore[scan.measurementId] ?: 0L)

    private suspend fun recoverIfUnclaimed(measurementId: String) {
        if (!claimed.add(measurementId)) return
        try {
            store.find(measurementId)?.let { recover(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "Could not recover an unfinished scan")
            scheduleRetry(measurementId, ScanFlowConstants.RECOVERY_BACKOFF_MS)
        } finally {
            release(measurementId)
        }
    }

    private suspend fun recover(scan: PendingScan) {
        when (val outcome = threeDLookRepository.awaitMeasurement(scan.measurementId).last()) {
            is ScanProgress.Success ->
                complete(scan, outcome.response)
                    .onSuccess { if (!scan.isSaved) notifyScanReady() }
                    .onFailure {
                        Timber.e(it, "Could not save a recovered scan")
                        onSaveRejected(scan)
                    }

            is ScanProgress.Failed -> {
                if (outcome.isFinal || (scan.isExpired(maxAgeFor(outcome)) && !outcome.isUnreachable)) {
                    discard(scan.measurementId)
                    if (!scan.isSaved) {
                        telemetry.scanFailed(outcome.reason)
                        notifyScanFailed()
                    }
                } else if (outcome.reason == ScanFailureReason.Timeout && !outcome.isUnreachable) {
                    backOff(scan.measurementId)
                } else {
                    scheduleRetry(scan.measurementId, ScanFlowConstants.RECOVERY_RETRY_MS)
                }
            }

            else -> Unit
        }
    }

    private suspend fun onSaveRejected(scan: PendingScan) {
        val rejections = saveRejections.merge(scan.measurementId, 1, Int::plus) ?: 1
        val isOwner = auth.currentUser?.uid == scan.userId
        if (isOwner && scan.isExpired() && rejections >= ScanFlowConstants.MIN_SAVE_REJECTIONS_BEFORE_DROP) {
            discard(scan.measurementId)
            telemetry.scanFailed(ScanFailureReason.Unknown)
            notifyScanFailed()
        } else {
            backOff(scan.measurementId)
        }
    }

    private fun PendingScan.isExpired(maxAgeMs: Long = ScanFlowConstants.PENDING_SCAN_MAX_AGE_MS): Boolean =
        System.currentTimeMillis() - startedAtMillis > maxAgeMs

    private fun maxAgeFor(failure: ScanProgress.Failed): Long =
        if (failure.retryable && failure.reason != ScanFailureReason.Timeout) {
            ScanFlowConstants.PENDING_SCAN_OUTAGE_MAX_AGE_MS
        } else {
            ScanFlowConstants.PENDING_SCAN_MAX_AGE_MS
        }

    private fun backOff(measurementId: String) {
        retryNotBefore[measurementId] = SystemClock.elapsedRealtime() + ScanFlowConstants.RECOVERY_BACKOFF_MS
        scheduleRetry(measurementId, ScanFlowConstants.RECOVERY_BACKOFF_MS)
    }

    private fun scheduleRetry(measurementId: String, delayMs: Long) {
        val retry = scope.launch {
            delay(delayMs)
            resumeUnfinished()
        }
        retryJobs.put(measurementId, retry)?.cancel()
    }

    private suspend fun <T> attemptLocally(action: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.e(e, "Local scan bookkeeping failed: %s", action)
        null
    }
}
