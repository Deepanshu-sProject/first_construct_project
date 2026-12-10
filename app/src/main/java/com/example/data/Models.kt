package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.Exclude
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class MaterialCategory(
    val displayName: String,
    val defaultUnit: String,
    val benchmarkWastagePct: Double
) {
    CEMENT("Cement", "bags", 3.0),
    STEEL("Steel Rebar", "kg", 5.0),
    BRICKS("Bricks / Blocks", "pcs", 6.0),
    SAND("River / M-Sand", "m3", 8.0),
    AGGREGATE("Aggregate", "m3", 7.0),
    CONCRETE("Ready-Mix Concrete", "m3", 4.0),
    TIMBER("Timber / Formwork", "ft", 7.0),
    OTHER("Other Materials", "units", 5.0);

    companion object {
        fun fromRaw(raw: String?): MaterialCategory =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: OTHER
    }
}

enum class WastageSeverity {
    OPTIMAL,
    WATCH,
    CRITICAL
}

@Keep
@IgnoreExtraProperties
data class MaterialLog(
    @DocumentId val id: String = "",
    val userId: String = "",
    val materialName: String = "",
    val category: String = MaterialCategory.CEMENT.name,
    val unit: String = "bags",
    val dateKey: String = todayDateKey(),
    val zone: String = "",
    val allocatedQty: Double = 0.0,
    val usedQty: Double = 0.0,
    val wastedQty: Double = 0.0,
    val unitCost: Double = 0.0,
    val source: String = "MANUAL",
    val notes: String? = null,
    val cameraName: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    @get:Exclude
    val categoryEnum: MaterialCategory
        get() = MaterialCategory.fromRaw(category)

    @get:Exclude
    val totalConsumedBase: Double
        get() = (usedQty + wastedQty).coerceAtLeast(allocatedQty)

    @get:Exclude
    val wastagePercent: Double
        get() {
            val denominator = if (allocatedQty > 0.0) allocatedQty else (usedQty + wastedQty)
            if (denominator <= 0.0) return 0.0
            return (wastedQty / denominator) * 100.0
        }

    @get:Exclude
    val wastageCost: Double
        get() = wastedQty * unitCost

    @get:Exclude
    val usedCost: Double
        get() = usedQty * unitCost

    @get:Exclude
    val severity: WastageSeverity
        get() {
            val benchmark = categoryEnum.benchmarkWastagePct
            return when {
                wastagePercent <= benchmark -> WastageSeverity.OPTIMAL
                wastagePercent <= benchmark * 1.75 -> WastageSeverity.WATCH
                else -> WastageSeverity.CRITICAL
            }
        }
}

@Keep
@IgnoreExtraProperties
data class CctvCamera(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val zone: String = "",
    val feedType: String = "IP_SNAPSHOT",
    val streamUrl: String? = null,
    val trackedMaterial: String = "ALL",
    val refreshSeconds: Int = 10,
    val active: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CctvScanReport(
    @DocumentId val id: String = "",
    val userId: String = "",
    val cameraName: String = "",
    val zone: String = "",
    val scanMode: String = "SINGLE_FRAME",
    val dateKey: String = todayDateKey(),
    val summary: String = "",
    val recommendedAction: String = "",
    val materialsCount: Int = 0,
    val totalEstimatedUsed: Double = 0.0,
    val totalEstimatedWasted: Double = 0.0,
    val alerts: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

data class DetectedMaterialUsage(
    val materialName: String,
    val category: MaterialCategory,
    val unit: String,
    val estimatedAllocatedQty: Double,
    val estimatedUsedQty: Double,
    val estimatedWastedQty: Double,
    val remainingStockQty: Double,
    val wastagePercent: Double,
    val confidence: String,
    val observation: String
)

data class CctvVisionAnalysis(
    val cameraName: String,
    val zone: String,
    val scanMode: String,
    val summary: String,
    val detectedMaterials: List<DetectedMaterialUsage>,
    val wastageAlerts: List<String>,
    val recommendedAction: String
)

data class WastageAuditInsight(
    val efficiencyGrade: String,
    val executiveSummary: String,
    val highestRiskMaterial: String,
    val estimatedRecoverableCost: String,
    val rootCauses: List<String>,
    val actionPlan: List<String>
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

sealed interface AiTaskState<out T> {
    data object Idle : AiTaskState<Nothing>
    data object Loading : AiTaskState<Nothing>
    data class Success<T>(val data: T) : AiTaskState<T>
    data class Error(val message: String) : AiTaskState<Nothing>
}

fun todayDateKey(): String {
    val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    return formatter.format(Date())
}

fun formatShortDate(dateKey: String): String {
    return try {
        val parser = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val out = SimpleDateFormat("MMM dd", Locale.US)
        val parsed = parser.parse(dateKey)
        if (parsed != null) out.format(parsed) else dateKey
    } catch (_: Exception) {
        dateKey
    }
}
