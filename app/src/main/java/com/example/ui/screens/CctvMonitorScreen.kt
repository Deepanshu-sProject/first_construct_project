package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AiTaskState
import com.example.data.CctvCamera
import com.example.data.CctvVisionAnalysis
import com.example.data.MaterialCategory
import com.example.data.UiState
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class FeedInputMode(val label: String) {
    IP_CCTV("IP CCTV Feed"),
    DEVICE_CAM("Device Cam"),
    IMPORT_FRAME("Import / Yard")
}

@Composable
fun CctvMonitorScreen(
    camerasState: UiState<List<CctvCamera>>,
    primaryFrame: Bitmap?,
    comparisonFrame: Bitmap?,
    lastFrameTimestamp: Long?,
    isFetchingIpFrame: Boolean,
    isPollingIpFeed: Boolean,
    ipFeedError: String?,
    analysisState: AiTaskState<CctvVisionAnalysis>,
    isSavingScan: Boolean,
    onSetPrimaryFrame: (Bitmap?, String?) -> Unit,
    onSetComparisonFrame: (Bitmap?, String?) -> Unit,
    onFetchIpOnce: (String, String, String) -> Unit,
    onToggleIpPolling: (String, String, String, Int) -> Unit,
    onAnalyzeFrames: (String, String, String, Boolean) -> Unit,
    onSaveAnalysis: (Boolean) -> Unit,
    onAddCamera: (String, String, String, String?, String, Int, () -> Unit) -> Unit,
    onDeleteCamera: (String) -> Unit
) {
    val context = LocalContext.current
    val cameras = (camerasState as? UiState.Success)?.data.orEmpty()

    var selectedCameraId by remember { mutableStateOf<String?>(null) }
    val selectedCamera = remember(cameras, selectedCameraId) {
        cameras.firstOrNull { it.id == selectedCameraId }
    }

    var inputMode by remember { mutableStateOf(FeedInputMode.IP_CCTV) }
    var useComparisonMode by remember { mutableStateOf(false) }
    var activeZone by remember(selectedCamera) { mutableStateOf(selectedCamera?.zone ?: "North Material Yard") }
    var activeCamName by remember(selectedCamera) { mutableStateOf(selectedCamera?.name ?: "Yard CCTV-01") }
    var activeTracked by remember(selectedCamera) { mutableStateOf(selectedCamera?.trackedMaterial ?: "ALL") }
    var streamUrl by remember(selectedCamera) { mutableStateOf(selectedCamera?.streamUrl.orEmpty()) }
    var authUsername by remember { mutableStateOf("") }
    var authPassword by remember { mutableStateOf("") }
    var showAddCameraDialog by remember { mutableStateOf(false) }
    var pickingForComparison by remember { mutableStateOf(false) }

    // Zero-permission Android Photo Picker (Play Policy compliant)
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            val decoded = decodeUriToBitmap(context, uri)
            if (decoded != null) {
                if (pickingForComparison) {
                    onSetComparisonFrame(decoded, "Loaded End-of-Day CCTV comparison frame.")
                } else {
                    onSetPrimaryFrame(decoded, "Loaded CCTV snapshot for analysis.")
                }
            }
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Saved Site CCTV Cameras Strip
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "CCTV Camera Access",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "Connect IP feeds or live site camera to measure daily usage",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    FilledTonalButton(
                        onClick = { showAddCameraDialog = true },
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("add_camera_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Camera")
                    }
                }
            }

            if (cameras.isNotEmpty()) {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(cameras, key = { it.id }) { cam ->
                            val isSelected = cam.id == selectedCamera?.id
                            Surface(
                                color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                shape = MaterialTheme.shapes.medium,
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier
                                    .widthIn(min = 180.dp, max = 240.dp)
                                    .clickable {
                                        selectedCameraId = cam.id
                                        activeCamName = cam.name
                                        activeZone = cam.zone
                                        activeTracked = cam.trackedMaterial
                                        streamUrl = cam.streamUrl.orEmpty()
                                        inputMode = if (cam.feedType == "DEVICE_CAMERA") {
                                            FeedInputMode.DEVICE_CAM
                                        } else {
                                            FeedInputMode.IP_CCTV
                                        }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Box(
                                                modifier = Modifier
                                                    .size(8.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (cam.active) MaterialTheme.colorScheme.tertiary
                                                        else MaterialTheme.colorScheme.outline
                                                    )
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = cam.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Text(
                                            text = "${cam.zone} • ${cam.trackedMaterial}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = { onDeleteCamera(cam.id) },
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Delete,
                                            contentDescription = "Delete camera",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. Feed Mode Selector
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FeedInputMode.entries.forEach { mode ->
                        FilterChip(
                            selected = inputMode == mode,
                            onClick = { inputMode = mode },
                            label = { Text(mode.label, maxLines = 1) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 3. Active Feed Panel (IP CCTV / Device Camera / Import)
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        when (inputMode) {
                            FeedInputMode.IP_CCTV -> {
                                CctvViewportBox(
                                    bitmap = primaryFrame,
                                    cameraName = activeCamName,
                                    zone = activeZone,
                                    isLive = isPollingIpFeed,
                                    timestampMillis = lastFrameTimestamp,
                                    emptyHint = "Enter a local IP CCTV JPEG snapshot or MJPEG URL below, or test with the yard calibration frame."
                                )

                                OutlinedTextField(
                                    value = streamUrl,
                                    onValueChange = { streamUrl = it },
                                    label = { Text("IP CCTV Snapshot / MJPEG URL") },
                                    placeholder = { Text("http://192.168.1.50/shot.jpg") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("cctv_url_input")
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = authUsername,
                                        onValueChange = { authUsername = it },
                                        label = { Text("User (optional)") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedTextField(
                                        value = authPassword,
                                        onValueChange = { authPassword = it },
                                        label = { Text("Password") },
                                        singleLine = true,
                                        visualTransformation = PasswordVisualTransformation(),
                                        modifier = Modifier.weight(1f)
                                    )
                                }

                                if (ipFeedError != null) {
                                    Text(
                                        text = ipFeedError,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { onFetchIpOnce(streamUrl, authUsername, authPassword) },
                                        enabled = streamUrl.isNotBlank() && !isFetchingIpFrame,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("fetch_ip_frame_button")
                                    ) {
                                        if (isFetchingIpFrame) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(18.dp),
                                                strokeWidth = 2.dp,
                                                color = MaterialTheme.colorScheme.onPrimary
                                            )
                                        } else {
                                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                        }
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Snap Frame")
                                    }

                                    FilledTonalButton(
                                        onClick = {
                                            onToggleIpPolling(
                                                streamUrl,
                                                authUsername,
                                                authPassword,
                                                selectedCamera?.refreshSeconds ?: 5
                                            )
                                        },
                                        enabled = streamUrl.isNotBlank() || isPollingIpFeed,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("toggle_live_poll_button")
                                    ) {
                                        Icon(
                                            imageVector = if (isPollingIpFeed) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(if (isPollingIpFeed) "Stop Live" else "Live Poll")
                                    }
                                }
                            }

                            FeedInputMode.DEVICE_CAM -> {
                                LiveDeviceCameraPanel(
                                    cameraLabel = activeCamName,
                                    onFrameCaptured = { bmp ->
                                        if (useComparisonMode && primaryFrame != null) {
                                            onSetComparisonFrame(bmp, "Captured End-of-Day frame from device camera.")
                                        } else {
                                            onSetPrimaryFrame(bmp, "Captured site frame from device camera.")
                                        }
                                    },
                                    onCaptureError = { msg ->
                                        onSetPrimaryFrame(primaryFrame, msg)
                                    }
                                )
                            }

                            FeedInputMode.IMPORT_FRAME -> {
                                CctvViewportBox(
                                    bitmap = primaryFrame,
                                    cameraName = activeCamName,
                                    zone = activeZone,
                                    isLive = false,
                                    timestampMillis = lastFrameTimestamp,
                                    emptyHint = "Import an exported NVR/CCTV snapshot from your gallery or load the built-in calibration yard frame."
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            pickingForComparison = false
                                            photoPicker.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                            )
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("pick_cctv_photo_button")
                                    ) {
                                        Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Pick Snapshot")
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            val sampleBmp = BitmapFactory.decodeResource(
                                                context.resources,
                                                R.drawable.img_cctv_yard_1796933021000
                                            )
                                            if (sampleBmp != null) {
                                                onSetPrimaryFrame(
                                                    sampleBmp,
                                                    "Loaded calibration yard frame for live AI Vision test."
                                                )
                                            }
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("load_calibration_yard_button")
                                    ) {
                                        Icon(Icons.Filled.Videocam, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Yard Test Frame", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4. Daily Shift Comparison (Morning vs Evening) + AI Vision Trigger
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Compare,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = "Morning vs. Evening Comparison",
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    Text(
                                        text = "Compare two CCTV frames to calculate exact daily usage",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Switch(
                                checked = useComparisonMode,
                                onCheckedChange = { useComparisonMode = it },
                                modifier = Modifier.testTag("comparison_mode_switch")
                            )
                        }

                        if (useComparisonMode) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                ComparisonSlotCard(
                                    label = "START OF DAY (A)",
                                    bitmap = primaryFrame,
                                    onPick = {
                                        pickingForComparison = false
                                        photoPicker.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                                ComparisonSlotCard(
                                    label = "END OF DAY (B)",
                                    bitmap = comparisonFrame,
                                    onPick = {
                                        pickingForComparison = true
                                        photoPicker.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = activeCamName,
                                onValueChange = { activeCamName = it },
                                label = { Text("Camera Label") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = activeZone,
                                onValueChange = { activeZone = it },
                                label = { Text("Site Zone") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Button(
                            onClick = {
                                onAnalyzeFrames(activeCamName, activeZone, activeTracked, useComparisonMode)
                            },
                            enabled = primaryFrame != null && analysisState !is AiTaskState.Loading,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("analyze_cctv_frame_button")
                        ) {
                            if (analysisState is AiTaskState.Loading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.5.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text("Analyzing Stockpiles & Wastage...")
                            } else {
                                Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    if (useComparisonMode) "Compare Shift Usage with AI"
                                    else "Determine Daily Usage with AI Vision",
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            // 5. AI Vision Analysis Results
            if (analysisState !is AiTaskState.Idle) {
                item {
                    CctvVisionResultCard(
                        analysisState = analysisState,
                        isSavingScan = isSavingScan,
                        onSaveWithLogs = { onSaveAnalysis(true) },
                        onSaveReportOnly = { onSaveAnalysis(false) }
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }

    if (showAddCameraDialog) {
        AddCameraDialog(
            onDismiss = { showAddCameraDialog = false },
            onConfirm = { name, zone, feedType, url, tracked, interval ->
                onAddCamera(name, zone, feedType, url, tracked, interval) {
                    showAddCameraDialog = false
                }
            }
        )
    }
}

@Composable
private fun CctvViewportBox(
    bitmap: Bitmap?,
    cameraName: String,
    zone: String,
    isLive: Boolean,
    timestampMillis: Long?,
    emptyHint: String
) {
    val timeText = remember(timestampMillis) {
        if (timestampMillis == null) "--:--:--"
        else SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(timestampMillis))
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(MaterialTheme.shapes.small)
            .background(Color(0xFF0A0E14))
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "CCTV camera frame",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Videocam,
                    contentDescription = null,
                    tint = Color(0xFF64748B),
                    modifier = Modifier.size(34.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = emptyHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF94A3B8)
                )
            }
        }

        // Tactical CCTV HUD
        Surface(
            color = Color.Black.copy(alpha = 0.68f),
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (isLive) Color(0xFFEF4444) else Color(0xFF38BDF8))
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "${if (isLive) "LIVE" else "FRAME"} • $cameraName",
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    maxLines = 1
                )
            }
        }

        Surface(
            color = Color.Black.copy(alpha = 0.68f),
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(8.dp)
        ) {
            Text(
                text = "$zone | $timeText",
                fontFamily = JetBrainsMonoFontFamily,
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFE2E8F0),
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun ComparisonSlotCard(
    label: String,
    bitmap: Bitmap?,
    onPick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.clickable(onClick = onPick)
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFF0A0E14)),
                contentAlignment = Alignment.Center
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = label,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = "Tap to Pick",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF94A3B8)
                    )
                }
            }
        }
    }
}

@Composable
private fun CctvVisionResultCard(
    analysisState: AiTaskState<CctvVisionAnalysis>,
    isSavingScan: Boolean,
    onSaveWithLogs: () -> Unit,
    onSaveReportOnly: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (analysisState) {
                is AiTaskState.Idle -> Unit
                is AiTaskState.Loading -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "Gemini Vision is counting visible materials and inspecting wastage hazards...",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                is AiTaskState.Error -> {
                    Text(
                        text = analysisState.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                is AiTaskState.Success -> {
                    val result = analysisState.data
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "AI Usage & Wastage Estimate",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = if (result.scanMode == "DAILY_COMPARISON") "SHIFT DIFF" else "SNAPSHOT",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Text(
                        text = result.summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    result.detectedMaterials.forEach { item ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = item.materialName,
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    Text(
                                        text = "${String.format(Locale.US, "%.1f", item.wastagePercent)}% waste",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (item.wastagePercent > item.category.benchmarkWastagePct) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.tertiary
                                        }
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Used: ${formatQty(item.estimatedUsedQty)} ${item.unit} • " +
                                        "Wasted: ${formatQty(item.estimatedWastedQty)} ${item.unit} • " +
                                        "Stock: ${formatQty(item.remainingStockQty)} ${item.unit}",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = item.observation,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    if (result.wastageAlerts.isNotEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Filled.Warning,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "WASTAGE ALERTS",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                result.wastageAlerts.forEach { alert ->
                                    Text(
                                        text = "• $alert",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
                        }
                    }

                    Text(
                        text = "Recommended Action: ${result.recommendedAction}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onSaveWithLogs,
                            enabled = !isSavingScan,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("save_cctv_to_logs_button")
                        ) {
                            Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (isSavingScan) "Saving..." else "Save & Log Daily Usage", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = onSaveReportOnly,
                            enabled = !isSavingScan,
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text("Report Only")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddCameraDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, String, String, String?, String, Int) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var zone by remember { mutableStateOf("") }
    var feedType by remember { mutableStateOf("IP_SNAPSHOT") }
    var url by remember { mutableStateOf("") }
    var trackedMaterial by remember { mutableStateOf("ALL") }
    var refreshSecondsText by remember { mutableStateOf("10") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Site CCTV Camera") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(80) },
                    label = { Text("Camera Name *") },
                    placeholder = { Text("Gate 1 Cement Yard Cam") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = zone,
                    onValueChange = { zone = it.take(80) },
                    label = { Text("Site Zone *") },
                    placeholder = { Text("Block A Laydown") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = feedType == "IP_SNAPSHOT",
                        onClick = { feedType = "IP_SNAPSHOT" },
                        label = { Text("IP Snapshot URL") }
                    )
                    FilterChip(
                        selected = feedType == "DEVICE_CAMERA",
                        onClick = { feedType = "DEVICE_CAMERA" },
                        label = { Text("Device Camera") }
                    )
                }
                if (feedType == "IP_SNAPSHOT") {
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it.take(500) },
                        label = { Text("Snapshot / MJPEG URL") },
                        placeholder = { Text("http://192.168.1.50/shot.jpg") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val options = listOf("ALL") + MaterialCategory.entries.filter { it != MaterialCategory.OTHER }.map { it.name }
                    items(options) { mat ->
                        FilterChip(
                            selected = trackedMaterial == mat,
                            onClick = { trackedMaterial = mat },
                            label = { Text(mat) }
                        )
                    }
                }
                OutlinedTextField(
                    value = refreshSecondsText,
                    onValueChange = { refreshSecondsText = it.filter { ch -> ch.isDigit() }.take(3) },
                    label = { Text("Auto-Poll Interval (2-300 sec)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val interval = refreshSecondsText.toIntOrNull()?.coerceIn(2, 300) ?: 10
                    onConfirm(
                        name.trim(),
                        zone.trim(),
                        feedType,
                        url.trim().ifBlank { null },
                        trackedMaterial,
                        interval
                    )
                },
                enabled = name.isNotBlank() && zone.isNotBlank()
            ) {
                Text("Save Camera")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

private fun decodeUriToBitmap(context: android.content.Context, uri: Uri): Bitmap? {
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                decoder.isMutableRequired = true
            }
        } else {
            @Suppress("DEPRECATION")
            MediaStore.Images.Media.getBitmap(context.contentResolver, uri)
        }
    } catch (_: Exception) {
        null
    }
}
