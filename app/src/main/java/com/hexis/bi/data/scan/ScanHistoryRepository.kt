package com.hexis.bi.data.scan

import com.google.android.gms.tasks.Task
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.hexis.bi.data.health.local.HealthLocalDataSource
import com.hexis.bi.data.scan.api.MeasurementResponse
import com.hexis.bi.utils.constants.ScanFirestoreConstants.COLLECTION_SCANS
import com.hexis.bi.utils.constants.ScanFirestoreConstants.COLLECTION_USERS
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_AGE
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_BMI
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_BMR
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_BODY_PROGRESS_BEFORE_MEASUREMENT_ID
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_BODY_PROGRESS_ID
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_BODY_PROGRESS_MODEL_URL
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_COMPLETED_AT
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_CREATED_AT
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_ESTIMATED_BMI
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_ESTIMATED_BMR
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_ESTIMATED_FAT_BODY_MASS
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_ESTIMATED_LEAN_BODY_MASS
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_ESTIMATED_WEIGHT
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_FAT_BODY_MASS
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_FAT_PERCENTAGE
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_GENDER
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_HAS_REPORTED_PROBLEM
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_HEIGHT
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_ID
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_LEAN_BODY_MASS
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_MODEL_3D_URL
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_SAVED_AT
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_STATUS
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_URL
import com.hexis.bi.utils.constants.ScanFirestoreConstants.FIELD_WEIGHT
import com.hexis.bi.utils.constants.ScanFirestoreConstants.PARAMS_DOC_ID
import com.hexis.bi.utils.constants.ScanFirestoreConstants.SCAN_HISTORY_DEFAULT_LIMIT
import com.hexis.bi.utils.constants.ScanFirestoreConstants.SUB_CIRCUMFERENCE_PARAMS
import com.hexis.bi.utils.constants.ScanFirestoreConstants.SUB_FRONT_LINEAR_PARAMS
import com.hexis.bi.utils.constants.ScanFirestoreConstants.SUB_SIDE_LINEAR_PARAMS
import com.hexis.bi.utils.constants.ScanFirestoreConstants.SUB_SUBSCRIPTION_INFO
import com.hexis.bi.utils.constants.ScanFlowConstants
import com.hexis.bi.utils.snakeToCamel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import timber.log.Timber
import java.time.Duration
import java.util.Date
import java.util.concurrent.ConcurrentHashMap

/**
 * How much to load from Firestore for a scan query.
 *
 * Parent scan documents are always read in full (no `.select()` field mask in this build).
 * Projection controls **subcollection** reads and **merged maps** on [ScanRecord]:
 *
 * - [TIMESTAMPS_ONLY]: no subcollections — for date-range checks (e.g. reminders).
 * - [LIST_SUMMARY]: parent summary fields + `circumferenceParams/data` only per scan — history list,
 *   top change vs previous, and Home intelligence gauges.
 * - [FULL]: circumference + front + side linear subdocs each once; merged [measurements] + linear maps; [model3dUrl] from parent — Results / deltas.
 */
enum class ScanFetchProjection {
    TIMESTAMPS_ONLY,
    LIST_SUMMARY,
    FULL,
}

data class ScanRecord(
    val id: String = "",
    /** 3DLOOK measurement UUID (the API `id`), distinct from the Firestore document id. */
    val measurementId: String? = null,
    val timestamp: Long = 0L,
    val hasReportedProblem: Boolean = false,
    val model3dUrl: String? = null,
    val measurements: Map<String, Float> = emptyMap(),
    /** Front-view linear / ANFA-style params (from API `front_linear_params`). */
    val frontLinearParams: Map<String, Float> = emptyMap(),
    /** Side-view linear / ANFA-style params (from API `side_linear_params`). */
    val sideLinearParams: Map<String, Float> = emptyMap(),
    val heightCm: Float? = null,
    val weightKg: Float? = null,
    val estimatedWeightKg: Float? = null,
    val bmi: Float? = null,
    val fatPercentage: Float? = null,
    val leanBodyMassKg: Float? = null,
    val fatBodyMassKg: Float? = null,
)

class SavedScan(val id: String, val commit: Task<Void>)

data class BodyProgressCache(
    val id: String,
    val modelUrl: String?,
)

class ScanHistoryRepository internal constructor(
    private val firestore: FirebaseFirestore,
    private val auth: FirebaseAuth,
    private val canonical: HealthLocalDataSource,
) {
    private val snapshotMutex = Mutex()
    private val savedDuringFetch = ConcurrentHashMap<Pair<String, String>, ScanRecord>()

    val updates: Flow<Unit> = canonical.changes
        .filter { it == HealthLocalDataSource.SOURCE_SCAN }
        .map { }

    suspend fun sync(): Result<Unit> = try {
        cachedFullSnapshot()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun scansCollection() =
        firestore.collection(COLLECTION_USERS)
            .document(auth.currentUser?.uid ?: error("Not authenticated"))
            .collection(COLLECTION_SCANS)

    suspend fun saveScan(
        response: MeasurementResponse,
        scan: PendingScan,
    ): Result<SavedScan> = runCatching {
        val userId = scan.userId
        val savedAtMillis = scan.startedAtMillis
        val docId = scan.documentId
        check(auth.currentUser?.uid == userId) { "The scan belongs to another account" }
        val scanRef = scansCollection().document(docId)

        val mainData = buildMap<String, Any?> {
            put(FIELD_ID, response.id)
            put(FIELD_STATUS, response.status)
            put(FIELD_HAS_REPORTED_PROBLEM, !response.errors.isNullOrEmpty())
            put(FIELD_URL, response.url)
            put(FIELD_CREATED_AT, response.createdAt)
            put(FIELD_COMPLETED_AT, response.completedAt)
            put(FIELD_SAVED_AT, Timestamp(Date(savedAtMillis)))
            put(FIELD_GENDER, response.gender)
            put(FIELD_MODEL_3D_URL, response.model3dUrl)
            put(FIELD_HEIGHT, response.height)
            put(FIELD_WEIGHT, response.weight)
            put(FIELD_AGE, response.age)
            put(FIELD_BMI, response.bmi)
            put(FIELD_BMR, response.bmr)
            put(FIELD_FAT_PERCENTAGE, response.fatPercentage)
            put(FIELD_LEAN_BODY_MASS, response.leanBodyMass)
            put(FIELD_FAT_BODY_MASS, response.fatBodyMass)
            put(FIELD_ESTIMATED_BMI, response.estimatedBmi)
            put(FIELD_ESTIMATED_BMR, response.estimatedBmr)
            put(FIELD_ESTIMATED_WEIGHT, response.estimatedWeight)
            put(FIELD_ESTIMATED_LEAN_BODY_MASS, response.estimatedLeanBodyMass)
            put(FIELD_ESTIMATED_FAT_BODY_MASS, response.estimatedFatBodyMass)
        }.filterValues { it != null }

        val batch = firestore.batch()
        batch.set(scanRef, mainData, SetOptions.merge())

        response.circumferenceParams?.let {
            batch.set(
                scanRef.collection(SUB_CIRCUMFERENCE_PARAMS).document(PARAMS_DOC_ID),
                jsonObjectToNumericMap(it)
            )
        }
        response.frontLinearParams?.let {
            batch.set(
                scanRef.collection(SUB_FRONT_LINEAR_PARAMS).document(PARAMS_DOC_ID),
                jsonObjectToNumericMap(it)
            )
        }
        response.sideLinearParams?.let {
            batch.set(
                scanRef.collection(SUB_SIDE_LINEAR_PARAMS).document(PARAMS_DOC_ID),
                jsonObjectToNumericMap(it)
            )
        }
        response.subscriptionInfo?.let {
            batch.set(
                scanRef.collection(SUB_SUBSCRIPTION_INFO).document(PARAMS_DOC_ID),
                jsonObjectToAnyMap(it)
            )
        }

        val commit = batch.commit()
        withTimeoutOrNull(ScanFlowConstants.SAVE_ACK_TIMEOUT_MS) { commit.await() }
        if (!commit.isComplete) Timber.w("saveScan: %s is queued until the connection returns", docId)
        check(auth.currentUser?.uid == userId) { "The account changed while the scan was being saved" }
        runCatching {
            val record = buildScanRecordFromResponse(response, docId, savedAtMillis)
            snapshotMutex.withLock {
                savedDuringFetch[userId to docId] = record
                canonical.storeScans(userId, listOf(record.toCanonicalAggregate()))
            }
        }.onFailure {
            if (it is CancellationException) throw it
            Timber.w(it, "saveScan: cached %s failed after the batch committed", docId)
        }
        if (commit.isComplete) commit.await()
        Timber.d("saveScan: wrote %s with %d fields", docId, mainData.size)
        SavedScan(docId, commit)
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun getLatestScan(): Result<ScanRecord?> =
        fetchRecentScans(limit = 1, projection = ScanFetchProjection.FULL).map { it.firstOrNull() }

    fun buildScanRecordFromResponse(
        response: MeasurementResponse,
        scanId: String,
        savedAtMillis: Long,
    ): ScanRecord {
        val circumference = response.circumferenceParams?.let { jsonObjectToFloatMap(it) }.orEmpty()
        val frontLinearParams =
            response.frontLinearParams?.let { jsonObjectToFloatMap(it) }.orEmpty()
        val sideLinearParams = response.sideLinearParams?.let { jsonObjectToFloatMap(it) }.orEmpty()
        val measurements = MeasurementMapper.mergeMeasurementParams(
            circumference = circumference,
            frontLinear = frontLinearParams,
            sideLinear = sideLinearParams,
        )

        return ScanRecord(
            id = scanId,
            measurementId = response.id,
            timestamp = savedAtMillis,
            hasReportedProblem = !response.errors.isNullOrEmpty(),
            model3dUrl = response.model3dUrl,
            measurements = measurements,
            frontLinearParams = frontLinearParams,
            sideLinearParams = sideLinearParams,
            heightCm = response.height?.toFloat(),
            weightKg = response.weight?.toFloat() ?: response.estimatedWeight?.toFloat(),
            estimatedWeightKg = response.estimatedWeight?.toFloat(),
            bmi = response.bmi?.toFloat() ?: response.estimatedBmi?.toFloat(),
            fatPercentage = response.fatPercentage?.toFloat(),
            leanBodyMassKg = response.leanBodyMass?.toFloat()
                ?: response.estimatedLeanBodyMass?.toFloat(),
            fatBodyMassKg = response.fatBodyMass?.toFloat()
                ?: response.estimatedFatBodyMass?.toFloat(),
        )
    }

    suspend fun getRecentScans(
        limit: Long = SCAN_HISTORY_DEFAULT_LIMIT,
        projection: ScanFetchProjection = ScanFetchProjection.FULL,
    ): Result<List<ScanRecord>> =
        fetchRecentScans(limit = limit, projection = projection)

    suspend fun getScansSavedSince(
        savedAtMillisInclusive: Long,
        projection: ScanFetchProjection = ScanFetchProjection.FULL,
    ): Result<List<ScanRecord>> =
        fetchScansSavedSince(savedAtMillisInclusive = savedAtMillisInclusive, projection = projection)

    suspend fun getBodyProgressCache(
        beforeMeasurementId: String,
        afterMeasurementId: String,
    ): Result<BodyProgressCache?> = runCatching {
        val doc = scanDocumentByMeasurementId(afterMeasurementId) ?: return@runCatching null
        if (doc.getString(FIELD_BODY_PROGRESS_BEFORE_MEASUREMENT_ID) != beforeMeasurementId) {
            return@runCatching null
        }
        val id = doc.getString(FIELD_BODY_PROGRESS_ID)?.takeUnless { it.isBlank() }
            ?: return@runCatching null
        BodyProgressCache(
            id = id,
            modelUrl = doc.getString(FIELD_BODY_PROGRESS_MODEL_URL)?.takeUnless { it.isBlank() },
        )
    }

    suspend fun saveBodyProgressCache(
        beforeMeasurementId: String,
        afterMeasurementId: String,
        progressId: String,
        modelUrl: String? = null,
    ): Result<Unit> = runCatching {
        val doc = scanDocumentByMeasurementId(afterMeasurementId)
            ?: error("Saved scan not found for measurement $afterMeasurementId")
        val fields = mutableMapOf<String, Any>(
            FIELD_BODY_PROGRESS_BEFORE_MEASUREMENT_ID to beforeMeasurementId,
            FIELD_BODY_PROGRESS_ID to progressId,
        )
        modelUrl?.takeUnless { it.isBlank() }?.let {
            fields[FIELD_BODY_PROGRESS_MODEL_URL] = it
        }
        doc.reference.set(fields, SetOptions.merge()).await()
    }

    /**
     * Loads one scan by document id with full measurement subdocs (for Results fast path).
     */
    suspend fun getScanRecordById(scanId: String): Result<ScanRecord?> = runCatching {
        cachedFullSnapshot().firstOrNull { it.id == scanId }
    }

    /**
     * Scans strictly older than [savedAtCutoff], newest first (for previous / before-previous rows).
     */
    suspend fun getOlderScanRecordsBefore(
        savedAtCutoff: Timestamp,
        limit: Long = 2,
    ): Result<List<ScanRecord>> = runCatching {
        cachedFullSnapshot().filter { it.timestamp < savedAtCutoff.toDate().time }
            .sortedByDescending { it.timestamp }.take(limit.toInt())
    }

    private suspend fun fetchRecentScans(
        limit: Long,
        projection: ScanFetchProjection,
    ): Result<List<ScanRecord>> = runCatching {
        cachedFullSnapshot().sortedByDescending { it.timestamp }.take(limit.toInt())
            .map { it.project(projection) }
    }

    private suspend fun fetchScansSavedSince(
        savedAtMillisInclusive: Long,
        projection: ScanFetchProjection,
    ): Result<List<ScanRecord>> = runCatching {
        cachedFullSnapshot().filter { it.timestamp >= savedAtMillisInclusive }
            .sortedByDescending { it.timestamp }.map { it.project(projection) }
    }

    private suspend fun cachedFullSnapshot(): List<ScanRecord> {
        val uid = auth.currentUser?.uid ?: error("Not authenticated")
        return canonical.singleFlight(uid, HealthLocalDataSource.SOURCE_SCAN) {
            if (canonical.scanSnapshotIsFresh(uid, SCAN_CACHE_TTL)) {
                canonical.logStats(uid)
                return@singleFlight canonical.scans(uid).map { it.toScanRecord() }
            }
            savedDuringFetch.keys.removeAll { it.first == uid }
            canonical.recordProviderCalls(uid, HealthLocalDataSource.SOURCE_SCAN, 1)
            val snapshot = scansCollection().orderBy(FIELD_SAVED_AT, Query.Direction.DESCENDING).get().await()
            val fetched = buildProjectedScanRecords(snapshot.documents, ScanFetchProjection.FULL)
            val records = snapshotMutex.withLock {
                withSavedDuringFetch(uid, fetched).also { merged ->
                    canonical.replaceScans(uid, merged.map { it.toCanonicalAggregate() })
                }
            }
            canonical.logStats(uid)
            records
        }
    }

    private fun withSavedDuringFetch(userId: String, fetched: List<ScanRecord>): List<ScanRecord> {
        val fetchedIds = fetched.mapTo(mutableSetOf()) { it.id }
        val missing = savedDuringFetch.filterKeys { (owner, id) -> owner == userId && id !in fetchedIds }.values
        return (fetched + missing).sortedByDescending { it.timestamp }
    }

    private fun ScanRecord.project(projection: ScanFetchProjection): ScanRecord = when (projection) {
        ScanFetchProjection.FULL -> this
        ScanFetchProjection.LIST_SUMMARY -> copy(frontLinearParams = emptyMap(), sideLinearParams = emptyMap())
        ScanFetchProjection.TIMESTAMPS_ONLY -> ScanRecord(id = id, timestamp = timestamp)
    }

    private suspend fun buildProjectedScanRecords(
        documents: List<DocumentSnapshot>,
        projection: ScanFetchProjection,
    ): List<ScanRecord> = coroutineScope {
        documents.map { doc ->
            async {
                when (projection) {
                    ScanFetchProjection.TIMESTAMPS_ONLY -> ScanRecord(
                        id = doc.id,
                        timestamp = doc.savedAtMillis(),
                    )

                    ScanFetchProjection.LIST_SUMMARY -> ScanRecord(
                        id = doc.id,
                        timestamp = doc.savedAtMillis(),
                        hasReportedProblem = doc.hasReportedProblem(),
                        measurements = loadSubNumericParams(doc, SUB_CIRCUMFERENCE_PARAMS),
                        weightKg = doc.numericField(FIELD_WEIGHT, FIELD_ESTIMATED_WEIGHT),
                        estimatedWeightKg = doc.numericField(FIELD_ESTIMATED_WEIGHT),
                        fatPercentage = doc.numericField(FIELD_FAT_PERCENTAGE),
                        leanBodyMassKg = doc.numericField(FIELD_LEAN_BODY_MASS, FIELD_ESTIMATED_LEAN_BODY_MASS),
                        fatBodyMassKg = doc.numericField(FIELD_FAT_BODY_MASS, FIELD_ESTIMATED_FAT_BODY_MASS),
                    )

                    ScanFetchProjection.FULL -> buildFullScanRecord(doc)
                }
            }
        }.awaitAll()
    }

    private suspend fun scanDocumentByMeasurementId(measurementId: String): DocumentSnapshot? =
        scansCollection()
            .whereEqualTo(FIELD_ID, measurementId)
            .limit(1)
            .get()
            .await()
            .documents
            .firstOrNull()

    /** Circumference + front/side linear maps merged into [measurements]; each subdoc read once. */
    private suspend fun buildFullScanRecord(doc: DocumentSnapshot): ScanRecord = coroutineScope {
        val circumferenceDeferred = async { loadSubNumericParams(doc, SUB_CIRCUMFERENCE_PARAMS) }
        val frontDeferred = async { loadSubNumericParams(doc, SUB_FRONT_LINEAR_PARAMS) }
        val sideDeferred = async { loadSubNumericParams(doc, SUB_SIDE_LINEAR_PARAMS) }

        val circumference = circumferenceDeferred.await()
        val frontLinearParams = frontDeferred.await()
        val sideLinearParams = sideDeferred.await()

        val measurements = MeasurementMapper.mergeMeasurementParams(
            circumference = circumference,
            frontLinear = frontLinearParams,
            sideLinear = sideLinearParams,
        )

        ScanRecord(
            id = doc.id,
            measurementId = doc.getString(FIELD_ID),
            timestamp = doc.savedAtMillis(),
            hasReportedProblem = doc.hasReportedProblem(),
            model3dUrl = doc.getString(FIELD_MODEL_3D_URL),
            measurements = measurements,
            frontLinearParams = frontLinearParams,
            sideLinearParams = sideLinearParams,
            heightCm = doc.numericField(FIELD_HEIGHT),
            weightKg = doc.numericField(FIELD_WEIGHT, FIELD_ESTIMATED_WEIGHT),
            estimatedWeightKg = doc.numericField(FIELD_ESTIMATED_WEIGHT),
            bmi = doc.numericField(FIELD_BMI, FIELD_ESTIMATED_BMI),
            fatPercentage = doc.numericField(FIELD_FAT_PERCENTAGE),
            leanBodyMassKg = doc.numericField(FIELD_LEAN_BODY_MASS, FIELD_ESTIMATED_LEAN_BODY_MASS),
            fatBodyMassKg = doc.numericField(FIELD_FAT_BODY_MASS, FIELD_ESTIMATED_FAT_BODY_MASS),
        )
    }

    private fun DocumentSnapshot.numericField(vararg keys: String): Float? {
        for (key in keys) {
            val v = (get(key) as? Number)?.toFloat()
            if (v != null) return v
        }
        return null
    }

    private fun DocumentSnapshot.savedAtMillis(): Long =
        getTimestamp(FIELD_SAVED_AT)?.toDate()?.time ?: 0L

    private fun DocumentSnapshot.hasReportedProblem(): Boolean {
        (get(FIELD_HAS_REPORTED_PROBLEM) as? Boolean)?.let { return it }
        return getString(FIELD_STATUS)
            ?.let { !it.equals(STATUS_SUCCESSFUL, ignoreCase = true) }
            ?: false
    }

    private suspend fun loadSubNumericParams(
        doc: DocumentSnapshot,
        sub: String,
    ): LinkedHashMap<String, Float> {
        val subDoc = doc.reference.collection(sub).document(PARAMS_DOC_ID).get().await()
        return parseNumericMap(subDoc.data)
    }

    private fun parseNumericMap(data: Map<String, Any>?): LinkedHashMap<String, Float> {
        val out = LinkedHashMap<String, Float>()
        data?.forEach { (key, value) ->
            val f = (value as? Number)?.toFloat()
                ?: (value as? String)?.toFloatOrNull()
            if (f != null) out[key] = f
        }
        return out
    }

    private fun jsonObjectToNumericMap(obj: JsonObject): Map<String, Double> =
        obj.mapNotNull { (key, value) ->
            val prim = value as? JsonPrimitive ?: return@mapNotNull null
            val d = prim.content.toDoubleOrNull() ?: return@mapNotNull null
            key.snakeToCamel() to d
        }.toMap()

    private fun jsonObjectToFloatMap(obj: JsonObject): Map<String, Float> =
        obj.mapNotNull { (key, value) ->
            val prim = value as? JsonPrimitive ?: return@mapNotNull null
            val f = prim.content.toFloatOrNull() ?: return@mapNotNull null
            key.snakeToCamel() to f
        }.toMap()

    private fun jsonObjectToAnyMap(obj: JsonObject): Map<String, Any> =
        obj.mapNotNull { (key, value) ->
            val prim = value as? JsonPrimitive ?: return@mapNotNull null
            val converted: Any = prim.content.toDoubleOrNull() ?: prim.content
            key.snakeToCamel() to converted
        }.toMap()

    private companion object {
        val SCAN_CACHE_TTL: Duration = Duration.ofHours(6)
        const val STATUS_SUCCESSFUL = "successful"
    }
}
