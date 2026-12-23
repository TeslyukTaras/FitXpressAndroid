package com.hexis.bi.ui.main.scan.startscan

import android.app.Application
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.viewModelScope
import com.hexis.bi.R
import com.hexis.bi.config.AppConfig
import com.hexis.bi.data.preferences.UserPreferencesRepository
import com.hexis.bi.data.scan.PendingScan
import com.hexis.bi.data.scan.PendingScanRepository
import com.hexis.bi.data.scan.ScanPhotoStore
import com.hexis.bi.data.scan.ScanProgress
import com.hexis.bi.data.scan.ScanResult
import com.hexis.bi.data.scan.ScanResultRepository
import com.hexis.bi.data.scan.ThreeDLookRepository
import com.hexis.bi.data.scan.api.MeasurementResponse
import com.hexis.bi.data.telemetry.ScanFailureReason
import com.hexis.bi.data.telemetry.Telemetry
import com.hexis.bi.data.user.UserRepository
import com.hexis.bi.ui.avatar.prefetchMetricAvatarModel
import com.hexis.bi.ui.base.BaseViewModel
import com.hexis.bi.ui.main.scan.ScanPurpose
import com.hexis.bi.utils.constants.ScanFlowConstants
import com.hexis.bi.utils.constants.ScanPhotoConstants
import com.hexis.bi.utils.calculateAge
import java.util.UUID
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

class StartScanViewModel internal constructor(
    application: Application,
    private val userRepository: UserRepository,
    private val threeDLookRepository: ThreeDLookRepository,
    private val scanResultRepository: ScanResultRepository,
    private val pendingScanRepository: PendingScanRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val scanPhotoStore: ScanPhotoStore,
    private val telemetry: Telemetry,
) : BaseViewModel(application) {

    private val _state = MutableStateFlow(StartScanState())
    val state: StateFlow<StartScanState> = _state.asStateFlow()
    private var scanPurpose: ScanPurpose = ScanPurpose.BodyScan
    private var personalizeHintEvaluated = false
    private var capture: PendingCapture? = null
    private var cameraActive = false
    private var isCleared = false

    val canStartNewScan: Boolean
        get() = !cameraActive && _state.value.isIdle

    fun onScreenEntered(purpose: ScanPurpose) {
        scanPurpose = if (!AppConfig.suitVisible && purpose == ScanPurpose.SuitSizeScan) {
            ScanPurpose.BodyScan
        } else purpose
        if (scanPurpose == ScanPurpose.BodyScan && canStartNewScan) startCamera()
    }

    fun onResultsRevealed() {
        _state.update { it.copy(resultsRevealed = true) }
    }

    fun onBodyResultsDisplayed() {
        if (personalizeHintEvaluated) return
        personalizeHintEvaluated = true
        viewModelScope.launch {
            if (!userPreferencesRepository.isPersonalizeResultsHintShown()) {
                userPreferencesRepository.setPersonalizeResultsHintShown()
                _state.update { it.copy(showPersonalizeResultsHint = true) }
            }
        }
    }

    fun onScanBlockHandled() {
        _state.update { it.copy(blockedReason = null) }
    }

    fun onPersonalizeResultsHintDismissed() {
        _state.update { it.copy(showPersonalizeResultsHint = false) }
    }

    fun startCamera() {
        _state.update { state ->
            if (state.isProcessing) return@update state
            state.copy(
                isComplete = false,
                completedScanId = null,
                resultsRevealed = false,
                scanProgress = null,
                isPreparingResults = false,
                scanErrorMessage = null,
                shouldLaunchCamera = true,
                shouldNavigateBack = false,
                errorAction = ScanErrorAction.Back,
            )
        }
    }

    fun updateVolume(volume: Float) {
        _state.update { it.copy(voiceVolume = volume) }
    }

    /**
     * DEAD CODE — retained temporarily.
     *
     * This method (plus [updateVolume], [StartScanState.currentStep]/`steps`/`voiceVolume`,
     * and the `VoiceGuidanceCard` / `StepIndicator` / `InstructionRow` composables in
     * [StartScanScreen]) drives a manual "how to scan" instruction flow that used to
     * precede the camera launch.
     *
     * The current design immediately launches the 3DLOOK SDK on screen entry
     * (`shouldLaunchCamera` defaults to true), so nothing calls `advance()` anymore.
     * We're keeping the code in place until the product decides whether the pre-scan
     * instructions flow is coming back; if it's abandoned, delete all of the above
     * and the matching fields on [StartScanState].
     */
    fun advance() {
        _state.update { state ->
            if (state.isComplete || state.isProcessing) return@update state

            val stepIndex = state.currentStep - 1
            val currentInstructions = state.steps[stepIndex]
            val nextPendingIndex = currentInstructions.indexOfFirst { !it.completed }

            if (nextPendingIndex != -1) {
                val updatedSteps = state.steps.toMutableList()
                val updatedInstructions = currentInstructions.toMutableList()
                updatedInstructions[nextPendingIndex] =
                    updatedInstructions[nextPendingIndex].copy(completed = true)
                updatedSteps[stepIndex] = updatedInstructions
                state.copy(steps = updatedSteps)
            } else if (state.currentStep < state.steps.size) {
                state.copy(currentStep = state.currentStep + 1)
            } else {
                state.copy(shouldLaunchCamera = true)
            }
        }
    }

    fun onCameraLaunched() {
        _state.update { it.copy(shouldLaunchCamera = false) }
    }

    fun onCameraOpening() = telemetry.scanStarted()

    fun onCameraActiveChanged(active: Boolean) {
        cameraActive = active
    }

    fun onPhotosReceived(frontUri: Uri, sideUri: Uri) {
        val pending = PendingCapture(
            front = frontUri,
            side = sideUri,
            userId = pendingScanRepository.currentUserId,
            scanId = UUID.randomUUID().toString(),
            startedAtMillis = System.currentTimeMillis(),
        )
        submit(pending)
    }

    /** SDK returned OK but photos were missing — relaunch camera. */
    fun onPhotoError() {
        Timber.w("onPhotoError — relaunching camera")
        telemetry.scanFailed(ScanFailureReason.MissingPhoto)
        _state.update { it.copy(shouldLaunchCamera = true) }
    }

    /** User backed out of the camera — leave the screen. */
    fun onCameraCancelled() {
        Timber.d("onCameraCancelled — navigating back")
        _state.update { it.copy(shouldNavigateBack = true) }
    }

    fun onErrorDismissed() {
        if (_state.value.scanErrorMessage == null) return
        val action = _state.value.errorAction
        clearError()
        val retried = capture?.takeIf { action == ScanErrorAction.Retry }
        if (retried != null) {
            submit(retried)
            return
        }
        _state.update {
            it.copy(
                errorAction = ScanErrorAction.Back,
                scanProgress = null,
                scanErrorMessage = null,
                isPreparingResults = false,
                shouldLaunchCamera = action == ScanErrorAction.Retake,
                shouldNavigateBack = action != ScanErrorAction.Retake,
            )
        }
    }

    private fun submit(pending: PendingCapture) {
        capture = pending
        _state.update {
            it.copy(
                scanProgress = ScanProgress.Submitting,
                scanErrorMessage = null,
                errorAction = ScanErrorAction.Back,
            )
        }
        pendingScanRepository.launchScan {
            try {
                process(pending)
            } catch (e: CancellationException) {
                if (capture != null && capture?.scan == null) pendingScanRepository.onUploadCancelled()
                scanPhotoStore.discard(pending.scanId)
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Scan submission failed")
                telemetry.scanFailed(ScanFailureReason.Unknown)
                val canResume = capture?.scan != null
                fail(
                    message = cleanScanErrorDetail(e.message.orEmpty())
                        .ifBlank { appContext.getString(R.string.scan_error_processing_failed) },
                    action = if (canResume) ScanErrorAction.Retry else ScanErrorAction.Retake,
                )
                if (!canResume) capture = null
            } finally {
                if (capture?.scanId != pending.scanId || capture?.scan != null) scanPhotoStore.discard(pending.scanId)
                capture?.scan?.let { releaseUnfinished(it) }
            }
        }
    }

    private fun releaseUnfinished(scan: PendingScan) {
        if (!isCleared) return
        pendingScanRepository.release(scan.measurementId)
        pendingScanRepository.resumeUnfinished()
    }

    private suspend fun process(pending: PendingCapture) {
        if (pending.userId == null || pending.userId != pendingScanRepository.currentUserId) {
            Timber.w("Dropping a scan because its account is no longer signed in")
            capture = null
            _state.update { it.copy(scanProgress = null, isPreparingResults = false, shouldNavigateBack = true) }
            return
        }
        if (pending.scan != null && pending.response != null) {
            save(pending.scan, pending.response)
            return
        }
        val progress = if (pending.scan != null) {
            threeDLookRepository.awaitMeasurement(pending.scan.measurementId)
        } else {
            createScan(keepPhotos(pending) ?: return) ?: return
        }
        progress.collect { onProgress(it) }
    }

    private suspend fun keepPhotos(pending: PendingCapture): PendingCapture? {
        if (pending.hasOwnPhotos) return pending
        return try {
            pending.copy(
                front = scanPhotoStore.keep(pending.scanId, pending.front, ScanPhotoConstants.FRONT_PHOTO_FILENAME),
                side = scanPhotoStore.keep(pending.scanId, pending.side, ScanPhotoConstants.SIDE_PHOTO_FILENAME),
                hasOwnPhotos = true,
            ).also { capture = it }
        } catch (e: IOException) {
            Timber.e(e, "Could not read the scan photos")
            telemetry.scanFailed(ScanFailureReason.PhotoLoadFailed)
            fail(appContext.getString(R.string.scan_error_processing_failed), ScanErrorAction.Retake)
            capture = null
            null
        }
    }

    private suspend fun createScan(pending: PendingCapture): Flow<ScanProgress>? {
        val profile = userRepository.getUser().getOrElse {
            Timber.e(it, "createScan: failed to load profile")
            if (resubmitInBackground()) return null
            failProfile(
                appContext.getString(R.string.scan_error_profile_load, it.message.orEmpty()),
                ScanFailureReason.ProfileLoadFailed,
                ScanErrorAction.Retry,
            )
            return null
        }

        val heightCm = profile.heightCm?.toFloat()
            ?: return missingProfileField(R.string.scan_error_missing_height)
        val weightKg = profile.weightKg?.toFloat()
        if (scanPurpose == ScanPurpose.BodyScan && weightKg == null) {
            return missingProfileField(R.string.scan_error_missing_weight)
        }
        val gender = profile.gender?.lowercase()
            ?: return missingProfileField(R.string.scan_error_missing_gender)
        val age = profile.dateOfBirth?.calculateAge()
            ?: return missingProfileField(R.string.scan_error_missing_age)

        return threeDLookRepository.submitScan(
            scanId = pending.scanId,
            frontPhoto = pending.front,
            sidePhoto = pending.side,
            heightCm = heightCm,
            weightKg = weightKg,
            gender = gender,
            age = age,
        )
    }

    private suspend fun onProgress(progress: ScanProgress) {
        when (progress) {
            is ScanProgress.Submitting -> _state.update { it.copy(scanProgress = progress) }

            is ScanProgress.Processing -> {
                _state.update { it.copy(scanProgress = progress) }
                val current = capture ?: return
                capture = current.copy(
                    scan = pendingScanRepository.track(progress.measurementId, current.startedAtMillis),
                )
            }

            is ScanProgress.Success -> {
                val current = capture ?: return
                val scan = current.scan ?: return
                capture = current.copy(response = progress.response)
                prewarmResultModelInBackground(progress.response.model3dUrl)
                save(scan, progress.response)
            }

            is ScanProgress.Failed -> onScanFailed(progress)

            is ScanProgress.Blocked -> {
                capture = null
                if (isCleared) pendingScanRepository.notifyScanBlocked()
                _state.update {
                    it.copy(scanProgress = null, isPreparingResults = false, blockedReason = progress.reason)
                }
            }
        }
    }

    private suspend fun save(scan: PendingScan, response: MeasurementResponse) {
        _state.update { it.copy(scanProgress = ScanProgress.Success(response), isPreparingResults = true) }
        val savedScanId = pendingScanRepository.complete(scan, response).getOrElse {
            Timber.e(it, "Could not save a completed scan")
            fail(appContext.getString(R.string.scan_error_save_failed), ScanErrorAction.Retry)
            return
        }
        capture = null
        pendingScanRepository.release(scan.measurementId)
        if (scanPurpose == ScanPurpose.BodyScan) pendingScanRepository.notifyScanReady()
        if (isCleared) return

        scanResultRepository.latestResult = ScanResult(
            measurementId = response.id,
            response = response,
            scanId = savedScanId,
            savedAtMillis = scan.startedAtMillis,
        )
        scanResultRepository.selectedScanId = savedScanId
        _state.update {
            it.copy(isComplete = true, completedScanId = savedScanId, isPreparingResults = false)
        }
    }

    private suspend fun onScanFailed(progress: ScanProgress.Failed) {
        val current = capture
        if (current?.scan != null && !progress.isFinal) {
            onProcessingInterrupted(current, progress)
            return
        }
        if (progress.retryable && current != null && current.submitRetries < ScanPhotoConstants.MAX_SAME_CAPTURE_RETRIES) {
            if (resubmitInBackground()) return
            capture = current.copy(submitRetries = current.submitRetries + 1)
            fail(appContext.getString(R.string.scan_error_connection_retry), ScanErrorAction.Retry)
            return
        }
        telemetry.scanFailed(progress.reason)
        progress.measurementId?.let { pendingScanRepository.discard(it) }
        current?.scan?.let { pendingScanRepository.release(it.measurementId) }
        capture = null
        fail(resolveFailureMessage(progress), ScanErrorAction.Retake)
        if (current != null && current.scan == null) threeDLookRepository.deleteUploadedPhotos(current.scanId)
    }

    private suspend fun onProcessingInterrupted(current: PendingCapture, progress: ScanProgress.Failed) {
        if (progress.retryable && current.processingRetries < ScanFlowConstants.MAX_PROCESSING_RETRIES) {
            capture = current.copy(processingRetries = current.processingRetries + 1)
            val messageRes = if (progress.reason == ScanFailureReason.Timeout && !progress.isUnreachable) progress.messageRes
            else R.string.scan_error_processing_retry
            fail(appContext.getString(messageRes), ScanErrorAction.Retry)
        } else {
            fail(appContext.getString(R.string.scan_error_processing_later), ScanErrorAction.Back)
            capture = null
            current.scan?.let { pendingScanRepository.release(it.measurementId) }
            pendingScanRepository.resumeUnfinished()
        }
    }

    private suspend fun resubmitInBackground(): Boolean {
        val current = capture ?: return false
        if (!isCleared || current.submitRetries >= ScanPhotoConstants.MAX_SAME_CAPTURE_RETRIES) return false
        val next = current.copy(submitRetries = current.submitRetries + 1)
        capture = next
        delay(ScanFlowConstants.BACKGROUND_RESUBMIT_DELAY_MS)
        process(next)
        return true
    }

    private suspend fun missingProfileField(@StringRes messageRes: Int): Flow<ScanProgress>? {
        failProfile(appContext.getString(messageRes), ScanFailureReason.MissingProfile, ScanErrorAction.Back)
        return null
    }

    private suspend fun failProfile(message: String, reason: ScanFailureReason, action: ScanErrorAction) {
        telemetry.scanFailed(reason)
        fail(message, action)
    }

    private suspend fun fail(message: String, action: ScanErrorAction) {
        if (isCleared && capture?.scan == null) pendingScanRepository.notifyScanFailed()
        _state.update {
            it.copy(
                scanProgress = null,
                isPreparingResults = false,
                scanErrorMessage = message,
                errorAction = action,
            )
        }
    }

    override fun onCleared() {
        isCleared = true
        if (!_state.value.isProcessing) capture?.let { handOver(it) }
        super.onCleared()
    }

    private fun handOver(current: PendingCapture) {
        val isAwaitingRetry = _state.value.scanErrorMessage != null && _state.value.errorAction == ScanErrorAction.Retry
        when {
            current.scan != null -> releaseUnfinished(current.scan)
            isAwaitingRetry -> submit(current)
            else -> scanPhotoStore.discard(current.scanId)
        }
    }

    private fun resolveFailureMessage(failure: ScanProgress.Failed): String {
        val base = appContext.getString(failure.messageRes)
        val detail = failure.detail
            ?.let(::cleanScanErrorDetail)
            ?.takeIf { it.isNotBlank() }
            ?: return base
        return appContext.getString(R.string.scan_error_with_detail, base, detail)
    }

    private fun cleanScanErrorDetail(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return trimmed
        val withoutException = trimmed
            .substringAfterLast("Exception: ", trimmed)
            .substringAfterLast("FirebaseFunctionsException: ", trimmed)
        val withoutCodePrefix = withoutException.replace(
            Regex("^(INTERNAL|INVALID_ARGUMENT|FAILED_PRECONDITION|UNAVAILABLE|UNKNOWN):\\s*"),
            "",
        )
        val withoutProviderPrefix = withoutCodePrefix
            .replace(
                Regex("^3DLook (createMeasurement|getMeasurement) failed with HTTP \\d+:\\s*"),
                "",
            )
        return withoutProviderPrefix
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun prewarmResultModelInBackground(modelUrl: String?) {
        val url = modelUrl?.takeUnless { it.isBlank() } ?: return
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            runCatching {
                prefetchMetricAvatarModel(appContext, url)
            }.onFailure {
                Timber.w(it, "Unable to prewarm completed scan model")
            }
        }
    }
}

private data class PendingCapture(
    val front: Uri,
    val side: Uri,
    val userId: String?,
    val scanId: String,
    val startedAtMillis: Long,
    val hasOwnPhotos: Boolean = false,
    val submitRetries: Int = 0,
    val processingRetries: Int = 0,
    val scan: PendingScan? = null,
    val response: MeasurementResponse? = null,
)
