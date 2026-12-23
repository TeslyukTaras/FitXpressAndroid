package com.hexis.bi.utils.constants

internal object ScanFlowConstants {
    const val POLL_INTERVAL_MS = 4_000L
    const val MAX_POLL_ATTEMPTS = 60
    const val MAX_CONSECUTIVE_POLL_FAILURES = 5
    const val POLL_CALL_TIMEOUT_SECONDS = 30L

    const val PHOTO_UPLOAD_STALL_CHECK_MS = 5_000L
    const val PHOTO_UPLOAD_MAX_IDLE_CHECKS = 36
    const val PHOTO_CLEANUP_TIMEOUT_MS = 5_000L

    const val SAVE_ACK_TIMEOUT_MS = 8_000L
    const val FIRST_SCAN_CHECK_TIMEOUT_MS = 5_000L
    const val OLDER_SCANS_TIMEOUT_MS = 5_000L

    const val AVATAR_REVEAL_TIMEOUT_MS = 8_000L
    const val AVATAR_FIRST_FRAME_FALLBACK_MS = 600L
    const val AVATAR_LOAD_ATTEMPTS = 3
    const val AVATAR_LOAD_RETRY_DELAY_MS = 1_000L

    const val MAX_PROCESSING_RETRIES = 2
    const val BACKGROUND_RESUBMIT_DELAY_MS = 30_000L
    const val RECOVERY_RETRY_MS = 5L * 60 * 1_000
    const val RECOVERY_BACKOFF_MS = 15L * 60 * 1_000
    const val MIN_SAVE_REJECTIONS_BEFORE_DROP = 3
    const val ACCOUNT_DELETION_HOLD_MS = 6L * 60 * 1_000
    const val MAX_CAUSE_DEPTH = 8
    const val PENDING_SCAN_OUTAGE_MAX_AGE_MS = 14L * 24 * 60 * 60 * 1_000
    const val PENDING_SCAN_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1_000
}
