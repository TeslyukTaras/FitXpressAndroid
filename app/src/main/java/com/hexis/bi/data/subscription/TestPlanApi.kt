package com.hexis.bi.data.subscription

import com.google.firebase.functions.FirebaseFunctions
import com.hexis.bi.utils.constants.SubscriptionConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import timber.log.Timber

class TestPlanApi(private val functions: FirebaseFunctions) {

    suspend fun grant(): Result<Unit> = try {
        functions.getHttpsCallable(SubscriptionConstants.FUNCTION_DEV_GRANT_TEST_PLAN).call().await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.w(e, "Could not grant a test plan")
        Result.failure(e)
    }
}
