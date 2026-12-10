package com.example.data

import android.content.Context
import com.example.R
import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

private val DATE_KEY_REGEX = Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$")
private val VALID_TRACKED_MATERIALS = setOf(
    "ALL", "CEMENT", "STEEL", "BRICKS", "SAND", "AGGREGATE", "CONCRETE", "TIMBER"
)

class SitePulseRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    private fun logsCollection(uid: String) =
        db.collection("users").document(uid).collection("material_logs")

    private fun camerasCollection(uid: String) =
        db.collection("users").document(uid).collection("cameras")

    private fun scansCollection(uid: String) =
        db.collection("users").document(uid).collection("cctv_scans")

    fun observeMaterialLogs(userId: String): Flow<List<MaterialLog>> = flow {
        val path = "users/$userId/material_logs"
        emitAll(
            logsCollection(userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        MaterialLog::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedWith(
                        compareByDescending<MaterialLog> { it.dateKey }
                            .thenByDescending { it.createdAt ?: Timestamp(0, 0) }
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeCameras(userId: String): Flow<List<CctvCamera>> = flow {
        val path = "users/$userId/cameras"
        emitAll(
            camerasCollection(userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CctvCamera::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeCctvScans(userId: String): Flow<List<CctvScanReport>> = flow {
        val path = "users/$userId/cctv_scans"
        emitAll(
            scansCollection(userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CctvScanReport::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun addMaterialLog(
        materialName: String,
        category: MaterialCategory,
        unit: String,
        dateKey: String,
        zone: String,
        allocatedQty: Double,
        usedQty: Double,
        wastedQty: Double,
        unitCost: Double,
        source: String = "MANUAL",
        notes: String? = null,
        cameraName: String? = null
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/material_logs"
        return try {
            val uid = requireUserId()
            val cleanName = materialName.trim().take(80)
            val cleanUnit = unit.trim().take(20)
            val cleanZone = zone.trim().take(80)
            val cleanDate = dateKey.trim().ifBlank { todayDateKey() }
            require(cleanName.isNotEmpty()) { "Material name is required." }
            require(cleanUnit.isNotEmpty()) { "Unit is required." }
            require(cleanZone.isNotEmpty()) { "Site zone is required." }
            require(DATE_KEY_REGEX.matches(cleanDate)) { "Date must use YYYY-MM-DD format." }
            require(allocatedQty in 0.0..1_000_000.0) { "Allocated quantity is out of valid range." }
            require(usedQty in 0.0..1_000_000.0) { "Used quantity is out of valid range." }
            require(wastedQty in 0.0..1_000_000.0) { "Wasted quantity is out of valid range." }
            require(unitCost in 0.0..1_000_000.0) { "Unit cost is out of valid range." }
            val safeSource = if (source == "CCTV_AI") "CCTV_AI" else "MANUAL"

            val docRef = logsCollection(uid).document()
            docPath = docRef.path
            val rawMap: Map<String, Any?> = mapOf(
                "userId" to uid,
                "materialName" to cleanName,
                "category" to category.name,
                "unit" to cleanUnit,
                "dateKey" to cleanDate,
                "zone" to cleanZone,
                "allocatedQty" to allocatedQty,
                "usedQty" to usedQty,
                "wastedQty" to wastedQty,
                "unitCost" to unitCost,
                "source" to safeSource,
                "notes" to notes?.trim()?.take(500)?.ifBlank { null },
                "cameraName" to cameraName?.trim()?.take(80)?.ifBlank { null },
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            @Suppress("UNCHECKED_CAST")
            val payload = rawMap.filterValues { it != null } as Map<String, Any>
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateMaterialLog(
        logId: String,
        materialName: String,
        category: MaterialCategory,
        unit: String,
        dateKey: String,
        zone: String,
        allocatedQty: Double,
        usedQty: Double,
        wastedQty: Double,
        unitCost: Double,
        notes: String?
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/material_logs/$logId"
        return try {
            val uid = requireUserId()
            require(logId.isNotBlank()) { "Log ID must not be blank." }
            val cleanName = materialName.trim().take(80)
            val cleanUnit = unit.trim().take(20)
            val cleanZone = zone.trim().take(80)
            val cleanDate = dateKey.trim()
            require(cleanName.isNotEmpty()) { "Material name is required." }
            require(cleanUnit.isNotEmpty()) { "Unit is required." }
            require(cleanZone.isNotEmpty()) { "Site zone is required." }
            require(DATE_KEY_REGEX.matches(cleanDate)) { "Date must use YYYY-MM-DD format." }
            require(allocatedQty in 0.0..1_000_000.0) { "Allocated quantity is out of valid range." }
            require(usedQty in 0.0..1_000_000.0) { "Used quantity is out of valid range." }
            require(wastedQty in 0.0..1_000_000.0) { "Wasted quantity is out of valid range." }
            require(unitCost in 0.0..1_000_000.0) { "Unit cost is out of valid range." }

            val docRef = logsCollection(uid).document(logId)
            docPath = docRef.path
            val updates = mutableMapOf<String, Any?>(
                "materialName" to cleanName,
                "category" to category.name,
                "unit" to cleanUnit,
                "dateKey" to cleanDate,
                "zone" to cleanZone,
                "allocatedQty" to allocatedQty,
                "usedQty" to usedQty,
                "wastedQty" to wastedQty,
                "unitCost" to unitCost,
                "notes" to notes?.trim()?.take(500)?.ifBlank { null },
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteMaterialLog(logId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/material_logs/$logId"
        return try {
            val uid = requireUserId()
            require(logId.isNotBlank()) { "Log ID must not be blank." }
            val docRef = logsCollection(uid).document(logId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun addCamera(
        name: String,
        zone: String,
        feedType: String,
        streamUrl: String?,
        trackedMaterial: String,
        refreshSeconds: Int
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/cameras"
        return try {
            val uid = requireUserId()
            val cleanName = name.trim().take(80)
            val cleanZone = zone.trim().take(80)
            require(cleanName.isNotEmpty()) { "Camera name is required." }
            require(cleanZone.isNotEmpty()) { "Zone is required." }
            val safeFeedType = if (feedType == "DEVICE_CAMERA") "DEVICE_CAMERA" else "IP_SNAPSHOT"
            val safeTracked = if (trackedMaterial in VALID_TRACKED_MATERIALS) trackedMaterial else "ALL"
            val safeRefresh = refreshSeconds.coerceIn(2, 300)

            val docRef = camerasCollection(uid).document()
            docPath = docRef.path
            val rawMap: Map<String, Any?> = mapOf(
                "userId" to uid,
                "name" to cleanName,
                "zone" to cleanZone,
                "feedType" to safeFeedType,
                "streamUrl" to streamUrl?.trim()?.take(500)?.ifBlank { null },
                "trackedMaterial" to safeTracked,
                "refreshSeconds" to safeRefresh,
                "active" to true,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            @Suppress("UNCHECKED_CAST")
            val payload = rawMap.filterValues { it != null } as Map<String, Any>
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun toggleCameraActive(cameraId: String, active: Boolean): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/cameras/$cameraId"
        return try {
            val uid = requireUserId()
            require(cameraId.isNotBlank()) { "Camera ID must not be blank." }
            val docRef = camerasCollection(uid).document(cameraId)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "active" to active,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteCamera(cameraId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/cameras/$cameraId"
        return try {
            val uid = requireUserId()
            require(cameraId.isNotBlank()) { "Camera ID must not be blank." }
            val docRef = camerasCollection(uid).document(cameraId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun saveCctvAnalysisAndLogs(
        analysis: CctvVisionAnalysis,
        dateKey: String = todayDateKey(),
        alsoLogMaterials: Boolean = true
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/cctv_scans"
        return try {
            val uid = requireUserId()
            val cleanDate = dateKey.trim().ifBlank { todayDateKey() }
            require(DATE_KEY_REGEX.matches(cleanDate)) { "Invalid date format." }

            val scanRef = scansCollection(uid).document()
            docPath = scanRef.path
            val totalUsed = analysis.detectedMaterials.sumOf { it.estimatedUsedQty }.coerceIn(0.0, 1_000_000.0)
            val totalWasted = analysis.detectedMaterials.sumOf { it.estimatedWastedQty }.coerceIn(0.0, 1_000_000.0)
            val safeScanMode = if (analysis.scanMode == "DAILY_COMPARISON") "DAILY_COMPARISON" else "SINGLE_FRAME"
            val boundedAlerts = analysis.wastageAlerts
                .map { it.trim().take(200) }
                .filter { it.isNotEmpty() }
                .take(10)

            val scanPayload: Map<String, Any> = mapOf(
                "userId" to uid,
                "cameraName" to analysis.cameraName.trim().ifBlank { "Site Camera" }.take(80),
                "zone" to analysis.zone.trim().ifBlank { "Main Yard" }.take(80),
                "scanMode" to safeScanMode,
                "dateKey" to cleanDate,
                "summary" to analysis.summary.trim().ifBlank { "CCTV material inspection completed." }.take(1000),
                "recommendedAction" to analysis.recommendedAction.trim().ifBlank { "Review stockpile storage practices." }.take(500),
                "materialsCount" to analysis.detectedMaterials.size.coerceIn(0, 100),
                "totalEstimatedUsed" to totalUsed,
                "totalEstimatedWasted" to totalWasted,
                "alerts" to boundedAlerts,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            scanRef.set(scanPayload).await()

            if (alsoLogMaterials) {
                for (item in analysis.detectedMaterials.take(15)) {
                    val allocated = item.estimatedAllocatedQty
                        .coerceAtLeast(item.estimatedUsedQty + item.estimatedWastedQty)
                        .coerceIn(0.0, 1_000_000.0)
                    val logResult = addMaterialLog(
                        materialName = item.materialName.ifBlank { item.category.displayName },
                        category = item.category,
                        unit = item.unit.ifBlank { item.category.defaultUnit },
                        dateKey = cleanDate,
                        zone = analysis.zone.ifBlank { "Main Yard" },
                        allocatedQty = allocated,
                        usedQty = item.estimatedUsedQty.coerceIn(0.0, 1_000_000.0),
                        wastedQty = item.estimatedWastedQty.coerceIn(0.0, 1_000_000.0),
                        unitCost = defaultEstimatedUnitCost(item.category),
                        source = "CCTV_AI",
                        notes = "${item.observation} (Confidence: ${item.confidence})",
                        cameraName = analysis.cameraName
                    )
                    if (logResult.isFailure) {
                        return logResult
                    }
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteCctvScan(scanId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/cctv_scans/$scanId"
        return try {
            val uid = requireUserId()
            require(scanId.isNotBlank()) { "Scan ID must not be blank." }
            val docRef = scansCollection(uid).document(scanId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    private fun defaultEstimatedUnitCost(category: MaterialCategory): Double = when (category) {
        MaterialCategory.CEMENT -> 8.5
        MaterialCategory.STEEL -> 1.15
        MaterialCategory.BRICKS -> 0.45
        MaterialCategory.SAND -> 38.0
        MaterialCategory.AGGREGATE -> 32.0
        MaterialCategory.CONCRETE -> 115.0
        MaterialCategory.TIMBER -> 4.2
        MaterialCategory.OTHER -> 10.0
    }
}
