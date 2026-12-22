package com.hexis.bi.data.scan

import androidx.datastore.preferences.core.edit
import com.hexis.bi.data.store.AppPreferencesDataStore
import com.hexis.bi.data.store.AppPreferencesKeys
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class PendingScan(
    val measurementId: String,
    val userId: String,
    val startedAtMillis: Long,
    val documentId: String,
    val isSaved: Boolean = false,
)

class PendingScanStore(app: AppPreferencesDataStore) {
    private val store = app.store
    private val key = AppPreferencesKeys.User.pendingScans
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun all(): List<PendingScan> = decode(store.data.first()[key])

    suspend fun find(measurementId: String): PendingScan? =
        all().firstOrNull { it.measurementId == measurementId }

    suspend fun add(scan: PendingScan) = update { scans ->
        scans.filterNot { it.measurementId == scan.measurementId } + scan
    }

    suspend fun remove(measurementId: String) = update { scans ->
        scans.filterNot { it.measurementId == measurementId }
    }

    suspend fun removeAllFor(userId: String) = update { scans ->
        scans.filterNot { it.userId == userId }
    }

    private suspend fun update(transform: (List<PendingScan>) -> List<PendingScan>) {
        store.edit { prefs -> prefs[key] = json.encodeToString(transform(decode(prefs[key]))) }
    }

    private fun decode(raw: String?): List<PendingScan> =
        raw?.let { runCatching { json.decodeFromString<List<PendingScan>>(it) }.getOrNull() }.orEmpty()
}
