package com.hexis.bi.utils.constants

internal object TelemetryEvents {
    const val HEALTH_SYNC_COMPLETED = "health_sync_completed"

    const val HEALTH_SYNC_FAILED = "health_sync_failed"

    const val INTELLIGENCE_RUN_COMPLETED = "intelligence_run_completed"

    const val SCAN_STARTED = "scan_started"

    const val FIRST_SCAN_COMPLETED = "first_scan_completed"

    const val SCAN_COMPLETED = "scan_completed"

    const val SCAN_COMPARISON_VIEWED = "scan_comparison_viewed"

    const val INSIGHTS_VIEWED = "insights_viewed"

    const val BODY_MODEL_VIEWED = "body_model_viewed"

    const val WEARABLE_CONNECTED = "wearable_connected"

    const val SIGN_UP = "sign_up"

    const val EMAIL_VERIFIED = "email_verified"

    const val PROFILE_COMPLETED = "profile_completed"

    const val MAYBE_LATER_SELECTED = "maybe_later_selected"

    const val START_FREE_SCAN_SELECTED = "start_free_scan_selected"

    const val PERSONAL_INFO_COMPLETED = "personal_info_completed"

    const val SCAN_FAILED = "scan_failed"

    const val SUBSCRIPTION_PAGE_VIEWED = "subscription_page_viewed"

    const val BEGIN_CHECKOUT = "begin_checkout"

    const val PURCHASE = "purchase"

    const val PAYMENT_FAILED = "payment_failed"
}

internal object TelemetryReasons {
    const val MISSING_PHOTO = "missing_photo"

    const val PHOTO_LOAD_FAILED = "photo_load_failed"

    const val MISSING_PROFILE = "missing_profile"

    const val PROFILE_LOAD_FAILED = "profile_load_failed"

    const val UNAUTHORIZED = "unauthorized"

    const val NETWORK_ERROR = "network_error"

    const val TIMEOUT = "timeout"

    const val HTTP_ERROR = "http_error"

    const val MEASUREMENT_FAILED = "measurement_failed"

    const val STORE_ERROR = "store_error"

    const val VERIFICATION_ERROR = "verification_error"

    const val UNKNOWN = "unknown"
}

internal object TelemetryParams {
    const val REASON = "reason"

    const val VALUE = "value"

    const val CURRENCY = "currency"

    const val TRIGGER = "trigger"

    const val DURATION_MS = "duration_ms"

    const val OUTCOME = "outcome"

    const val FAILED_OPERATION_COUNT = "failed_operation_count"

    const val STAGE = "stage"

    const val ERROR_CODE = "error_code"

    const val STILL_LEARNING = "still_learning"

    const val FINDING_COUNT = "finding_count"

    const val METRICS_OK = "metrics_ok"

    const val METRICS_TOTAL = "metrics_total"
}

internal object TelemetryUserProperties {
    const val STILL_LEARNING = "still_learning"
}

internal object TelemetryTriggers {
    const val BACKGROUND = "background"

    const val NEW_CONNECTION = "new_connection"

    const val FOREGROUND = "foreground"

    const val LAUNCH = "launch"

    const val MANUAL_REFRESH = "manual_refresh"
}

internal object TelemetryOutcomes {
    const val COMPLETE = "complete"

    const val EMPTY = "empty"

    const val PARTIAL = "partial"

    const val FAILED = "failed"
}

internal object TelemetryStages {
    const val SCAN_SYNC = "scan_sync"

    const val QUICK_SYNC_SOURCE = "quick_sync_source"

    const val HISTORICAL_BACKFILL = "historical_backfill"
}

internal object TelemetryErrorCodes {
    const val UNKNOWN = "unknown"

    const val SOURCE_UNAVAILABLE = "health/source_unavailable"

    const val NOT_AUTHENTICATED = "health/not_authenticated"

    const val BACKFILL_FAILED = "health/backfill_failed"

    const val FIRESTORE_DOMAIN = "firestore"

    const val FUNCTIONS_DOMAIN = "functions"

    const val AUTH_DOMAIN = "auth"

    const val IO_DOMAIN = "io"
}

internal object TelemetryWorkData {
    const val KEY_TRIGGER = "telemetry_trigger"
}
