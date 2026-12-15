package com.hexis.bi.data.user

import com.hexis.bi.data.telemetry.Telemetry

class ProfileCompletionTracker internal constructor(
    private val userRepository: UserRepository,
    private val telemetry: Telemetry,
) {
    suspend fun updateFields(fields: Map<String, Any?>): Result<Unit> {
        val wasIncomplete = userRepository.getUser().map { !it.hasRequiredFields() }.getOrDefault(false)
        return userRepository.updateFields(fields).onSuccess {
            if (wasIncomplete && userRepository.getUser().map { it.hasRequiredFields() }.getOrDefault(false)) {
                telemetry.profileCompleted()
            }
        }
    }
}

private fun UserProfile.hasRequiredFields(): Boolean =
    dateOfBirth != null && !gender.isNullOrBlank() && heightCm != null && weightKg != null
