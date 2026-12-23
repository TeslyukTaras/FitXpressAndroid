package com.hexis.bi.ui.main.scan.startscan

import androidx.annotation.StringRes
import com.hexis.bi.R
import com.hexis.bi.data.scan.ScanProgress
import com.hexis.bi.domain.subscription.ScanBlockReason

data class ScanInstruction(
    @StringRes val textRes: Int,
    val completed: Boolean = false,
)

enum class ScanErrorAction(@StringRes val labelRes: Int) {
    Back(R.string.action_back),
    Retake(R.string.action_rescan),
    Retry(R.string.action_retry),
}

data class StartScanState(
    val currentStep: Int = 1,
    val voiceVolume: Float = 0.7f,
    val steps: List<List<ScanInstruction>> = defaultSteps,
    val isComplete: Boolean = false,
    val completedScanId: String? = null,
    val resultsRevealed: Boolean = false,
    val scanProgress: ScanProgress? = null,
    val isPreparingResults: Boolean = false,
    val scanErrorMessage: String? = null,
    val shouldLaunchCamera: Boolean = false,
    val shouldNavigateBack: Boolean = false,
    val errorAction: ScanErrorAction = ScanErrorAction.Back,
    val showPersonalizeResultsHint: Boolean = false,
    val blockedReason: ScanBlockReason? = null,
) {
    val isProcessing: Boolean
        get() = isPreparingResults ||
                scanProgress is ScanProgress.Submitting ||
                scanProgress is ScanProgress.Processing

    val isIdle: Boolean
        get() = !isProcessing && !isComplete && scanErrorMessage == null && !shouldNavigateBack
}

private val defaultSteps = listOf(
    listOf(
        ScanInstruction(R.string.scan_step_1_a),
        ScanInstruction(R.string.scan_step_1_b),
    ),
    listOf(
        ScanInstruction(R.string.scan_step_2_a),
        ScanInstruction(R.string.scan_step_2_b),
    ),
    listOf(
        ScanInstruction(R.string.scan_step_3_a),
        ScanInstruction(R.string.scan_step_3_b),
    ),
)
