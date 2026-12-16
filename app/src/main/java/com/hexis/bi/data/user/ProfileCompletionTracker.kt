package com.hexis.bi.data.user

import com.hexis.bi.data.telemetry.Telemetry
import com.hexis.bi.data.user.FirestoreSchema.UserFields

class ProfileCompletionTracker internal constructor(
    private val userRepository: UserRepository,
    private val telemetry: Telemetry,
) {
    suspend fun updateFields(fields: Map<String, Any?>): Result<Unit> {
        val before = userRepository.getUser().getOrNull()
        return userRepository.updateFields(fields).onSuccess {
            if (before != null && !before.hasRequiredFields() && before.completedBy(fields)) {
                telemetry.profileCompleted()
            }
        }
    }
}

internal fun UserProfile.hasRequiredFields(): Boolean =
    dateOfBirth != null && !gender.isNullOrBlank() && heightCm != null && weightKg != null

private fun UserProfile.completedBy(fields: Map<String, Any?>): Boolean {
    fun present(key: String, current: Any?): Boolean =
        if (fields.containsKey(key)) fields[key].isPresent() else current.isPresent()
    return present(UserFields.DATE_OF_BIRTH, dateOfBirth) &&
        present(UserFields.GENDER, gender) &&
        present(UserFields.HEIGHT_CM, heightCm) &&
        present(UserFields.WEIGHT_KG, weightKg)
}

private fun Any?.isPresent(): Boolean = this != null && (this !is String || isNotBlank())
