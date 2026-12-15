package com.hexis.bi.data.user

import android.content.Context
import com.hexis.bi.data.user.FirestoreSchema.UserFields
import com.hexis.bi.utils.detectCountry
import timber.log.Timber

class CountryBackfill(
    private val context: Context,
    private val userRepository: UserRepository,
) {
    suspend fun run() {
        val profile = userRepository.getUser().getOrNull() ?: return
        if (!profile.country.isNullOrBlank()) return
        val country = detectCountry(context) ?: return
        userRepository.updateFields(mapOf(UserFields.COUNTRY to country))
            .onFailure { Timber.w(it, "Country backfill failed") }
    }
}
