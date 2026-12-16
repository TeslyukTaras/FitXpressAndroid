package com.hexis.bi.data.telemetry

import com.hexis.bi.utils.constants.TelemetryOutcomes
import com.hexis.bi.utils.constants.TelemetryReasons
import com.hexis.bi.utils.constants.TelemetryStages
import com.hexis.bi.utils.constants.TelemetryTriggers

internal enum class SyncTrigger(val wire: String) {
    Background(TelemetryTriggers.BACKGROUND),
    NewConnection(TelemetryTriggers.NEW_CONNECTION),
    Foreground(TelemetryTriggers.FOREGROUND),
    Launch(TelemetryTriggers.LAUNCH),
    ManualRefresh(TelemetryTriggers.MANUAL_REFRESH),
    ;

    companion object {
        fun ofWire(wire: String?): SyncTrigger =
            entries.firstOrNull { it.wire == wire } ?: Background
    }
}

internal enum class SyncStage(val wire: String) {
    ScanSync(TelemetryStages.SCAN_SYNC),
    QuickSyncSource(TelemetryStages.QUICK_SYNC_SOURCE),
    HistoricalBackfill(TelemetryStages.HISTORICAL_BACKFILL),
}

internal enum class SyncOutcome(val wire: String) {
    Complete(TelemetryOutcomes.COMPLETE),
    Empty(TelemetryOutcomes.EMPTY),
    Partial(TelemetryOutcomes.PARTIAL),
    Failed(TelemetryOutcomes.FAILED),
}

enum class ScanFailureReason(internal val wire: String) {
    MissingPhoto(TelemetryReasons.MISSING_PHOTO),
    PhotoLoadFailed(TelemetryReasons.PHOTO_LOAD_FAILED),
    MissingProfile(TelemetryReasons.MISSING_PROFILE),
    ProfileLoadFailed(TelemetryReasons.PROFILE_LOAD_FAILED),
    Unauthorized(TelemetryReasons.UNAUTHORIZED),
    NetworkError(TelemetryReasons.NETWORK_ERROR),
    Timeout(TelemetryReasons.TIMEOUT),
    HttpError(TelemetryReasons.HTTP_ERROR),
    MeasurementFailed(TelemetryReasons.MEASUREMENT_FAILED),
    Unknown(TelemetryReasons.UNKNOWN),
}

enum class PaymentFailureReason(internal val wire: String) {
    StoreError(TelemetryReasons.STORE_ERROR),
    VerificationError(TelemetryReasons.VERIFICATION_ERROR),
    Unknown(TelemetryReasons.UNKNOWN),
}

internal interface Telemetry {
    fun healthSyncCompleted(
        trigger: SyncTrigger,
        durationMs: Long,
        outcome: SyncOutcome,
        failedOperationCount: Int,
    )

    fun healthSyncFailed(trigger: SyncTrigger, stage: SyncStage, error: Throwable)

    fun intelligenceRunCompleted(
        durationMs: Long,
        stillLearning: Boolean,
        findingCount: Int,
        metricsOk: Int,
        metricsTotal: Int,
    )

    fun scanStarted()

    fun firstScanCompleted()

    fun scanCompleted()

    fun scanComparisonViewed()

    fun insightsViewed()

    fun bodyModelViewed()

    fun wearableConnected()

    fun signUp()

    fun emailVerified()

    fun profileCompleted()

    fun maybeLaterSelected()

    fun startFreeScanSelected()

    fun personalInfoCompleted()

    fun scanFailed(reason: ScanFailureReason)

    fun subscriptionPageViewed()

    fun beginCheckout()

    fun purchase(priceMicros: Long?, currency: String?)

    fun paymentFailed(reason: PaymentFailureReason)

    fun identify(userId: String?)
}
