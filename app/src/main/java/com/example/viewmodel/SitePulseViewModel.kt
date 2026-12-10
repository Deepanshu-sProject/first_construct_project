package com.example.viewmodel

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AiTaskState
import com.example.data.CctvCamera
import com.example.data.CctvScanReport
import com.example.data.CctvVisionAnalysis
import com.example.data.IpCameraClient
import com.example.data.MaterialCategory
import com.example.data.MaterialLog
import com.example.data.SiteAiService
import com.example.data.SitePulseRepository
import com.example.data.UiState
import com.example.data.WastageAuditInsight
import com.example.data.todayDateKey
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val TAG = "SitePulseVM"
private const val STOP_TIMEOUT_MILLIS = 5000L

data class DailySeriesPoint(
    val dateKey: String,
    val usedQty: Double,
    val wastedQty: Double
)

data class CategoryBreakdown(
    val category: MaterialCategory,
    val totalAllocated: Double,
    val totalUsed: Double,
    val totalWasted: Double,
    val wastagePercent: Double,
    val wastageCost: Double
)

data class DashboardMetrics(
    val totalAllocated: Double = 0.0,
    val totalUsed: Double = 0.0,
    val totalWasted: Double = 0.0,
    val overallWastagePercent: Double = 0.0,
    val efficiencyScore: Double = 100.0,
    val totalWastageCost: Double = 0.0,
    val dailySeries: List<DailySeriesPoint> = emptyList(),
    val categoryBreakdowns: List<CategoryBreakdown> = emptyList()
)

class SitePulseViewModel(
    private val repository: SitePulseRepository,
    private val aiService: SiteAiService,
    private val ipCameraClient: IpCameraClient,
    private val currentUserId: String
) : ViewModel() {

    val logsState: StateFlow<UiState<List<MaterialLog>>> =
        repository.observeMaterialLogs(currentUserId)
            .map<List<MaterialLog>, UiState<List<MaterialLog>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing material logs", rootError)
                emit(UiState.Error(rootError.message ?: "Failed to load material logs."))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading
            )

    val camerasState: StateFlow<UiState<List<CctvCamera>>> =
        repository.observeCameras(currentUserId)
            .map<List<CctvCamera>, UiState<List<CctvCamera>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing CCTV cameras", rootError)
                emit(UiState.Error(rootError.message ?: "Failed to load CCTV cameras."))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading
            )

    val scansState: StateFlow<UiState<List<CctvScanReport>>> =
        repository.observeCctvScans(currentUserId)
            .map<List<CctvScanReport>, UiState<List<CctvScanReport>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing CCTV scan reports", rootError)
                emit(UiState.Error(rootError.message ?: "Failed to load scan reports."))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading
            )

    private val _cctvAnalysisState = MutableStateFlow<AiTaskState<CctvVisionAnalysis>>(AiTaskState.Idle)
    val cctvAnalysisState: StateFlow<AiTaskState<CctvVisionAnalysis>> = _cctvAnalysisState.asStateFlow()

    private val _wastageAuditState = MutableStateFlow<AiTaskState<WastageAuditInsight>>(AiTaskState.Idle)
    val wastageAuditState: StateFlow<AiTaskState<WastageAuditInsight>> = _wastageAuditState.asStateFlow()

    private val _primaryFrame = MutableStateFlow<Bitmap?>(null)
    val primaryFrame: StateFlow<Bitmap?> = _primaryFrame.asStateFlow()

    private val _comparisonFrame = MutableStateFlow<Bitmap?>(null)
    val comparisonFrame: StateFlow<Bitmap?> = _comparisonFrame.asStateFlow()

    private val _isFetchingIpFrame = MutableStateFlow(false)
    val isFetchingIpFrame: StateFlow<Boolean> = _isFetchingIpFrame.asStateFlow()

    private val _isPollingIpFeed = MutableStateFlow(false)
    val isPollingIpFeed: StateFlow<Boolean> = _isPollingIpFeed.asStateFlow()

    private val _ipFeedError = MutableStateFlow<String?>(null)
    val ipFeedError: StateFlow<String?> = _ipFeedError.asStateFlow()

    private val _lastFrameTimestamp = MutableStateFlow<Long?>(null)
    val lastFrameTimestamp: StateFlow<Long?> = _lastFrameTimestamp.asStateFlow()

    private val _userMessage = MutableStateFlow<String?>(null)
    val userMessage: StateFlow<String?> = _userMessage.asStateFlow()

    private val _isSavingScan = MutableStateFlow(false)
    val isSavingScan: StateFlow<Boolean> = _isSavingScan.asStateFlow()

    private var ipPollingJob: Job? = null

    fun clearMessage() {
        _userMessage.value = null
    }

    fun setPrimaryFrame(bitmap: Bitmap?, label: String? = null) {
        _primaryFrame.value = bitmap
        _lastFrameTimestamp.value = if (bitmap != null) System.currentTimeMillis() else null
        _ipFeedError.value = null
        if (label != null) {
            _userMessage.value = label
        }
    }

    fun setComparisonFrame(bitmap: Bitmap?, label: String? = null) {
        _comparisonFrame.value = bitmap
        if (label != null) {
            _userMessage.value = label
        }
    }

    fun clearCctvAnalysis() {
        _cctvAnalysisState.value = AiTaskState.Idle
    }

    fun fetchIpSnapshotOnce(url: String, username: String, password: String) {
        viewModelScope.launch {
            _isFetchingIpFrame.value = true
            _ipFeedError.value = null
            val result = ipCameraClient.fetchSnapshot(url, username, password)
            _isFetchingIpFrame.value = false
            result.onSuccess { bitmap ->
                _primaryFrame.value = bitmap
                _lastFrameTimestamp.value = System.currentTimeMillis()
            }.onFailure { err ->
                _ipFeedError.value = err.message ?: "Unable to connect to IP CCTV feed."
            }
        }
    }

    fun toggleIpPolling(url: String, username: String, password: String, intervalSeconds: Int) {
        if (_isPollingIpFeed.value) {
            stopIpPolling()
            return
        }
        val safeIntervalMs = (intervalSeconds.coerceIn(2, 60)) * 1000L
        _isPollingIpFeed.value = true
        _ipFeedError.value = null
        ipPollingJob?.cancel()
        ipPollingJob = viewModelScope.launch {
            while (isActive) {
                _isFetchingIpFrame.value = true
                val result = ipCameraClient.fetchSnapshot(url, username, password)
                _isFetchingIpFrame.value = false
                result.onSuccess { bitmap ->
                    _primaryFrame.value = bitmap
                    _lastFrameTimestamp.value = System.currentTimeMillis()
                    _ipFeedError.value = null
                }.onFailure { err ->
                    _ipFeedError.value = err.message ?: "IP feed connection lost."
                    stopIpPolling()
                    return@launch
                }
                delay(safeIntervalMs)
            }
        }
    }

    fun stopIpPolling() {
        ipPollingJob?.cancel()
        ipPollingJob = null
        _isPollingIpFeed.value = false
    }

    fun analyzeCurrentCctvFrames(
        cameraName: String,
        zone: String,
        trackedMaterial: String,
        useComparisonMode: Boolean
    ) {
        val frame1 = _primaryFrame.value
        if (frame1 == null) {
            _userMessage.value = "Capture, fetch, or load a CCTV frame before running AI analysis."
            return
        }
        val frame2 = if (useComparisonMode) _comparisonFrame.value else null
        if (useComparisonMode && frame2 == null) {
            _userMessage.value = "Add an End-of-Day frame to run Morning vs. Evening usage comparison."
            return
        }

        viewModelScope.launch {
            _cctvAnalysisState.value = AiTaskState.Loading
            try {
                val result = aiService.analyzeCctvFrames(
                    primaryFrame = frame1,
                    comparisonFrame = frame2,
                    cameraName = cameraName.ifBlank { "Site Camera" },
                    zone = zone.ifBlank { "Main Material Yard" },
                    trackedMaterial = trackedMaterial.ifBlank { "ALL" }
                )
                _cctvAnalysisState.value = AiTaskState.Success(result)
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "CCTV vision analysis timed out", e)
                _cctvAnalysisState.value = AiTaskState.Error("CCTV vision analysis timed out. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "CCTV vision analysis failed", e)
                _cctvAnalysisState.value = AiTaskState.Error(
                    e.localizedMessage ?: "Failed to analyze CCTV footage."
                )
            }
        }
    }

    fun saveCurrentVisionAnalysis(alsoLogMaterials: Boolean = true) {
        val success = _cctvAnalysisState.value as? AiTaskState.Success ?: return
        viewModelScope.launch {
            _isSavingScan.value = true
            val result = repository.saveCctvAnalysisAndLogs(
                analysis = success.data,
                dateKey = todayDateKey(),
                alsoLogMaterials = alsoLogMaterials
            )
            _isSavingScan.value = false
            result.onSuccess {
                _userMessage.value = if (alsoLogMaterials) {
                    "Saved AI scan report and ${success.data.detectedMaterials.size} daily material logs."
                } else {
                    "Saved AI scan report to cloud history."
                }
            }.onFailure { err ->
                _userMessage.value = err.message ?: "Failed to save AI scan report."
            }
        }
    }

    fun runWastageAudit(logs: List<MaterialLog>) {
        if (logs.isEmpty()) {
            _userMessage.value = "Add at least one daily material log before running an AI wastage audit."
            return
        }
        viewModelScope.launch {
            _wastageAuditState.value = AiTaskState.Loading
            try {
                val insight = aiService.generateWastageAudit(logs)
                _wastageAuditState.value = AiTaskState.Success(insight)
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Wastage audit timed out", e)
                _wastageAuditState.value = AiTaskState.Error("AI wastage audit timed out. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Wastage audit failed", e)
                _wastageAuditState.value = AiTaskState.Error(
                    e.localizedMessage ?: "Failed to run AI wastage audit."
                )
            }
        }
    }

    fun saveMaterialLog(
        editingLogId: String?,
        materialName: String,
        category: MaterialCategory,
        unit: String,
        dateKey: String,
        zone: String,
        allocatedQty: Double,
        usedQty: Double,
        wastedQty: Double,
        unitCost: Double,
        notes: String?,
        onDone: () -> Unit
    ) {
        viewModelScope.launch {
            val result = if (editingLogId.isNullOrBlank()) {
                repository.addMaterialLog(
                    materialName = materialName,
                    category = category,
                    unit = unit,
                    dateKey = dateKey,
                    zone = zone,
                    allocatedQty = allocatedQty,
                    usedQty = usedQty,
                    wastedQty = wastedQty,
                    unitCost = unitCost,
                    source = "MANUAL",
                    notes = notes
                )
            } else {
                repository.updateMaterialLog(
                    logId = editingLogId,
                    materialName = materialName,
                    category = category,
                    unit = unit,
                    dateKey = dateKey,
                    zone = zone,
                    allocatedQty = allocatedQty,
                    usedQty = usedQty,
                    wastedQty = wastedQty,
                    unitCost = unitCost,
                    notes = notes
                )
            }
            result.onSuccess {
                _userMessage.value = if (editingLogId.isNullOrBlank()) "Daily material log added." else "Material log updated."
                onDone()
            }.onFailure { err ->
                _userMessage.value = err.message ?: "Could not save material log."
            }
        }
    }

    fun deleteMaterialLog(logId: String) {
        viewModelScope.launch {
            val result = repository.deleteMaterialLog(logId)
            result.onSuccess {
                _userMessage.value = "Material log deleted."
            }.onFailure { err ->
                _userMessage.value = err.message ?: "Could not delete material log."
            }
        }
    }

    fun addCamera(
        name: String,
        zone: String,
        feedType: String,
        streamUrl: String?,
        trackedMaterial: String,
        refreshSeconds: Int,
        onDone: () -> Unit
    ) {
        viewModelScope.launch {
            val result = repository.addCamera(
                name = name,
                zone = zone,
                feedType = feedType,
                streamUrl = streamUrl,
                trackedMaterial = trackedMaterial,
                refreshSeconds = refreshSeconds
            )
            result.onSuccess {
                _userMessage.value = "CCTV camera \"$name\" saved."
                onDone()
            }.onFailure { err ->
                _userMessage.value = err.message ?: "Could not save CCTV camera."
            }
        }
    }

    fun toggleCameraActive(camera: CctvCamera) {
        viewModelScope.launch {
            val result = repository.toggleCameraActive(camera.id, !camera.active)
            result.onFailure { err ->
                _userMessage.value = err.message ?: "Could not update camera status."
            }
        }
    }

    fun deleteCamera(cameraId: String) {
        viewModelScope.launch {
            val result = repository.deleteCamera(cameraId)
            result.onSuccess {
                _userMessage.value = "Camera removed."
            }.onFailure { err ->
                _userMessage.value = err.message ?: "Could not remove camera."
            }
        }
    }

    fun deleteCctvScan(scanId: String) {
        viewModelScope.launch {
            val result = repository.deleteCctvScan(scanId)
            result.onSuccess {
                _userMessage.value = "Scan report deleted."
            }.onFailure { err ->
                _userMessage.value = err.message ?: "Could not delete scan report."
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopIpPolling()
    }
}

fun computeDashboardMetrics(logs: List<MaterialLog>): DashboardMetrics {
    if (logs.isEmpty()) return DashboardMetrics()
    val totalAllocated = logs.sumOf { it.allocatedQty }
    val totalUsed = logs.sumOf { it.usedQty }
    val totalWasted = logs.sumOf { it.wastedQty }
    val base = if (totalAllocated > 0.0) totalAllocated else (totalUsed + totalWasted)
    val overallPct = if (base > 0.0) (totalWasted / base) * 100.0 else 0.0
    val efficiency = (100.0 - overallPct).coerceIn(0.0, 100.0)
    val totalWastageCost = logs.sumOf { it.wastageCost }

    val dailySeries = logs
        .groupBy { it.dateKey }
        .entries
        .sortedBy { it.key }
        .takeLast(7)
        .map { (date, dayLogs) ->
            DailySeriesPoint(
                dateKey = date,
                usedQty = dayLogs.sumOf { it.usedQty },
                wastedQty = dayLogs.sumOf { it.wastedQty }
            )
        }

    val categoryBreakdowns = logs
        .groupBy { it.categoryEnum }
        .map { (category, catLogs) ->
            val alloc = catLogs.sumOf { it.allocatedQty }
            val used = catLogs.sumOf { it.usedQty }
            val wasted = catLogs.sumOf { it.wastedQty }
            val denom = if (alloc > 0.0) alloc else (used + wasted)
            val pct = if (denom > 0.0) (wasted / denom) * 100.0 else 0.0
            CategoryBreakdown(
                category = category,
                totalAllocated = alloc,
                totalUsed = used,
                totalWasted = wasted,
                wastagePercent = pct,
                wastageCost = catLogs.sumOf { it.wastageCost }
            )
        }
        .sortedByDescending { it.wastagePercent }

    return DashboardMetrics(
        totalAllocated = totalAllocated,
        totalUsed = totalUsed,
        totalWasted = totalWasted,
        overallWastagePercent = overallPct,
        efficiencyScore = efficiency,
        totalWastageCost = totalWastageCost,
        dailySeries = dailySeries,
        categoryBreakdowns = categoryBreakdowns
    )
}
