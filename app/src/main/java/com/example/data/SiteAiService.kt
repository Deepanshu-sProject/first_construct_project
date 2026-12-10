package com.example.data

import android.graphics.Bitmap
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.roundToInt

private const val TAG = "SiteAiService"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

class SiteAiService {

    private val cctvVisionSchema = Schema.obj(
        properties = mapOf(
            "summary" to Schema.string(description = "Concise 2-sentence engineering summary of construction materials visible, estimated daily consumption, and wastage observations."),
            "recommendedAction" to Schema.string(description = "Immediate practical site action to reduce material wastage."),
            "wastageAlerts" to Schema.array(
                items = Schema.string(),
                description = "Up to 6 concise wastage or improper storage alerts visible in the frame(s)."
            ),
            "detectedMaterials" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "materialName" to Schema.string(description = "Specific construction material name, e.g., Portland Cement Bags, TMT Steel Rebar, Clay Bricks, Washed Sand."),
                        "category" to Schema.enumeration(
                            values = listOf("CEMENT", "STEEL", "BRICKS", "SAND", "AGGREGATE", "CONCRETE", "TIMBER", "OTHER"),
                            description = "Standardized category enum."
                        ),
                        "unit" to Schema.string(description = "Measurement unit such as bags, kg, pcs, m3, ft."),
                        "estimatedAllocatedQty" to Schema.double(description = "Estimated starting/allocated quantity visible or implied for the day."),
                        "estimatedUsedQty" to Schema.double(description = "Estimated daily material quantity consumed."),
                        "estimatedWastedQty" to Schema.double(description = "Estimated wasted or damaged quantity (spillage, torn bags, offcuts, broken bricks)."),
                        "remainingStockQty" to Schema.double(description = "Estimated remaining stockpile visible in the latest frame."),
                        "wastagePercent" to Schema.double(description = "Estimated wastage percentage from 0 to 100."),
                        "confidence" to Schema.enumeration(
                            values = listOf("HIGH", "MEDIUM", "LOW"),
                            description = "Visual estimation confidence level."
                        ),
                        "observation" to Schema.string(description = "Short specific visual note about how the quantity or wastage was determined.")
                    )
                ),
                description = "Detected construction materials with usage and wastage estimates."
            )
        )
    )

    private val wastageAuditSchema = Schema.obj(
        properties = mapOf(
            "efficiencyGrade" to Schema.enumeration(
                values = listOf("A", "B", "C", "D", "F"),
                description = "Overall site material efficiency grade."
            ),
            "executiveSummary" to Schema.string(description = "Concise 2-3 sentence summary of construction material efficiency across logged data."),
            "highestRiskMaterial" to Schema.string(description = "The single material category or item driving the highest wastage or financial loss."),
            "estimatedRecoverableCost" to Schema.string(description = "Formatted estimated recoverable cost savings if wastage meets industry benchmarks."),
            "rootCauses" to Schema.array(
                items = Schema.string(),
                description = "3 to 4 concrete root causes of material wastage inferred from the logs."
            ),
            "actionPlan" to Schema.array(
                items = Schema.string(),
                description = "3 to 5 prioritized operational steps for the site engineer to implement immediately."
            )
        )
    )

    private fun visionConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = cctvVisionSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private fun auditConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = wastageAuditSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryVisionModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = visionConfig(ThinkingLevel.LOW)
        )
    }

    private val fallbackVisionModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = visionConfig(ThinkingLevel.MINIMAL)
        )
    }

    private val primaryAuditModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = auditConfig(ThinkingLevel.LOW)
        )
    }

    private val fallbackAuditModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = auditConfig(ThinkingLevel.MINIMAL)
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    private fun scaleBitmapForVision(bitmap: Bitmap, maxDimension: Int = 1024): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val longest = max(width, height)
        if (longest <= maxDimension) return bitmap
        val ratio = maxDimension.toFloat() / longest.toFloat()
        val newW = (width * ratio).roundToInt().coerceAtLeast(1)
        val newH = (height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, newW, newH, true)
    }

    suspend fun analyzeCctvFrames(
        primaryFrame: Bitmap,
        comparisonFrame: Bitmap?,
        cameraName: String,
        zone: String,
        trackedMaterial: String
    ): CctvVisionAnalysis {
        val scanMode = if (comparisonFrame != null) "DAILY_COMPARISON" else "SINGLE_FRAME"
        val scaledPrimary = scaleBitmapForVision(primaryFrame)
        val scaledSecondary = comparisonFrame?.let { scaleBitmapForVision(it) }

        val promptText = if (scaledSecondary != null) {
            """
            You are a senior construction site quantity surveyor inspecting CCTV footage from "$cameraName" in zone "$zone" (focus material: $trackedMaterial).
            Image 1 is the START-OF-DAY (morning) CCTV snapshot.
            Image 2 is the END-OF-DAY (evening) CCTV snapshot.
            Compare the stockpiles between Image 1 and Image 2 to estimate:
            1. Every visible construction material group (cement bags, steel rebar, bricks/blocks, sand, aggregate, concrete, timber).
            2. Starting stock (estimatedAllocatedQty), daily consumption (estimatedUsedQty = decrease in stockpile), remaining stock (remainingStockQty), and estimated wastage (estimatedWastedQty from broken pallets, torn bags, spillage, scattered offcuts, uncovered weather exposure).
            3. Actionable wastage alerts and one concrete site recommendation.
            Provide realistic numeric estimates grounded in what is visible in the images.
            """.trimIndent()
        } else {
            """
            You are a senior construction site quantity surveyor inspecting a CCTV snapshot from "$cameraName" in zone "$zone" (focus material: $trackedMaterial).
            Analyze the visible construction materials in this frame:
            1. Identify each visible construction material group (cement bags, steel rebar, bricks/blocks, sand, aggregate, concrete, timber).
            2. Estimate the visible stockpile quantity (remainingStockQty), estimated daily allocated quantity (estimatedAllocatedQty), estimated daily usage rate (estimatedUsedQty), and estimated visible or risk-adjusted wastage (estimatedWastedQty) based on pallet integrity, broken units, spillage, improper stacking, or weather exposure.
            3. Highlight any wastage hazards in wastageAlerts and provide one clear site recommendation.
            If no construction materials are visible, return an empty detectedMaterials array and explain clearly in summary.
            """.trimIndent()
        }

        val inputContent = content {
            text(promptText)
            image(scaledPrimary)
            if (scaledSecondary != null) {
                image(scaledSecondary)
            }
        }

        val jsonString = runWithFallback(primaryVisionModel, fallbackVisionModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(inputContent).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            buffer.toString()
        }

        if (jsonString.isBlank()) {
            throw IllegalStateException("AI vision model returned an empty response.")
        }

        val root = JSONObject(jsonString)
        val summary = root.optString("summary", "Inspection completed.")
        val recommendedAction = root.optString(
            "recommendedAction",
            "Verify open stockpiles are covered and tally daily issue slips."
        )
        val alertsArray = root.optJSONArray("wastageAlerts")
        val alerts = buildList {
            if (alertsArray != null) {
                for (i in 0 until alertsArray.length()) {
                    val value = alertsArray.optString(i).trim()
                    if (value.isNotEmpty()) add(value)
                }
            }
        }

        val materialsArray = root.optJSONArray("detectedMaterials")
        val detected = buildList {
            if (materialsArray != null) {
                for (i in 0 until materialsArray.length()) {
                    val obj = materialsArray.optJSONObject(i) ?: continue
                    val category = MaterialCategory.fromRaw(obj.optString("category"))
                    val alloc = obj.optDouble("estimatedAllocatedQty", 0.0).coerceAtLeast(0.0)
                    val used = obj.optDouble("estimatedUsedQty", 0.0).coerceAtLeast(0.0)
                    val wasted = obj.optDouble("estimatedWastedQty", 0.0).coerceAtLeast(0.0)
                    val remaining = obj.optDouble("remainingStockQty", 0.0).coerceAtLeast(0.0)
                    val pct = obj.optDouble("wastagePercent", 0.0).coerceIn(0.0, 100.0)
                    add(
                        DetectedMaterialUsage(
                            materialName = obj.optString("materialName", category.displayName),
                            category = category,
                            unit = obj.optString("unit", category.defaultUnit).ifBlank { category.defaultUnit },
                            estimatedAllocatedQty = alloc,
                            estimatedUsedQty = used,
                            estimatedWastedQty = wasted,
                            remainingStockQty = remaining,
                            wastagePercent = pct,
                            confidence = obj.optString("confidence", "MEDIUM"),
                            observation = obj.optString("observation", "Detected in CCTV frame.")
                        )
                    )
                }
            }
        }

        return CctvVisionAnalysis(
            cameraName = cameraName,
            zone = zone,
            scanMode = scanMode,
            summary = summary,
            detectedMaterials = detected,
            wastageAlerts = alerts,
            recommendedAction = recommendedAction
        )
    }

    suspend fun generateWastageAudit(logs: List<MaterialLog>): WastageAuditInsight {
        val logLines = logs.take(40).joinToString(separator = "\n") { log ->
            "- Date: ${log.dateKey} | Zone: ${log.zone} | Material: ${log.materialName} (${log.category}) | " +
                "Allocated: ${log.allocatedQty} ${log.unit}, Used: ${log.usedQty}, Wasted: ${log.wastedQty} " +
                "(${String.format("%.1f", log.wastagePercent)}%), UnitCost: $${String.format("%.2f", log.unitCost)}, " +
                "WastageLoss: $${String.format("%.2f", log.wastageCost)}, Source: ${log.source}, Notes: ${log.notes.orEmpty()}"
        }

        val prompt = """
            You are a construction cost control and lean-site engineering advisor.
            Analyze the following daily construction material usage and wastage logs.
            Compare wastage percentages against construction industry benchmarks:
            Cement <= 3%, Steel Rebar <= 5%, Bricks <= 6%, Sand <= 8%, Aggregate <= 7%, Concrete <= 4%, Timber <= 7%.
            
            Daily Logs:
            $logLines
            
            Provide an objective wastage audit with efficiency grade, executive summary, highest risk material,
            estimated recoverable cost in USD, root causes, and prioritized site actions.
        """.trimIndent()

        val jsonString = runWithFallback(primaryAuditModel, fallbackAuditModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            buffer.toString()
        }

        if (jsonString.isBlank()) {
            throw IllegalStateException("AI wastage audit returned an empty response.")
        }

        val root = JSONObject(jsonString)
        val rootCausesArr = root.optJSONArray("rootCauses")
        val rootCauses = buildList {
            if (rootCausesArr != null) {
                for (i in 0 until rootCausesArr.length()) {
                    val item = rootCausesArr.optString(i).trim()
                    if (item.isNotEmpty()) add(item)
                }
            }
        }
        val actionArr = root.optJSONArray("actionPlan")
        val actionPlan = buildList {
            if (actionArr != null) {
                for (i in 0 until actionArr.length()) {
                    val item = actionArr.optString(i).trim()
                    if (item.isNotEmpty()) add(item)
                }
            }
        }

        return WastageAuditInsight(
            efficiencyGrade = root.optString("efficiencyGrade", "B"),
            executiveSummary = root.optString("executiveSummary", "Audit complete."),
            highestRiskMaterial = root.optString("highestRiskMaterial", "N/A"),
            estimatedRecoverableCost = root.optString("estimatedRecoverableCost", "$0.00"),
            rootCauses = rootCauses,
            actionPlan = actionPlan
        )
    }
}
