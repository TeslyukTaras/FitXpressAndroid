package com.hexis.bi.ui.main.settings

import android.app.Application
import com.hexis.bi.R
import com.hexis.bi.data.subscription.TestPlanApi
import com.hexis.bi.ui.base.BaseViewModel

class DebugSettingsViewModel(
    application: Application,
    private val testPlanApi: TestPlanApi,
) : BaseViewModel(application) {

    fun grantTestPlan() {
        if (isLoading.value) return
        launch {
            testPlanApi.grant()
                .onSuccess { setMessage(R.string.debug_test_plan_granted) }
                .onFailure { setMessage(R.string.debug_test_plan_failed, it.message.orEmpty()) }
        }
    }
}
