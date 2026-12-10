package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.authStateFlow
import com.example.auth.signOutUser
import com.example.data.IpCameraClient
import com.example.data.MaterialLog
import com.example.data.SiteAiService
import com.example.data.SitePulseRepository
import com.example.data.UiState
import com.example.firebase.configureAppCheck
import com.example.ui.screens.AddEditMaterialLogDialog
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.CctvMonitorScreen
import com.example.ui.screens.MaterialLogsScreen
import com.example.ui.screens.OverviewScreen
import com.example.ui.screens.ReportsAndSiteScreen
import com.example.ui.theme.SitePulseTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.example.viewmodel.SitePulseViewModel

enum class SitePulseTab(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    OVERVIEW("overview", R.string.nav_overview, Icons.Filled.Analytics, Icons.Outlined.Analytics),
    CCTV("cctv", R.string.nav_cctv, Icons.Filled.Videocam, Icons.Outlined.Videocam),
    LOGS("logs", R.string.nav_logs, Icons.Filled.Inventory2, Icons.Outlined.Inventory2),
    REPORTS("reports", R.string.nav_reports, Icons.Filled.Assessment, Icons.Outlined.Assessment)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent BEFORE UI, ViewModels, or Firebase operations.
        configureAppCheck(this, intent)

        enableEdgeToEdge()

        setContent {
            SitePulseTheme {
                SitePulseRoot()
            }
        }
    }
}

@Composable
private fun SitePulseRoot() {
    val auth = Firebase.auth
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)

    val user = currentUser
    if (user == null) {
        AuthScreen(onAuthSuccess = { /* authStateFlow updates automatically */ })
    } else {
        key(user.uid) {
            SitePulseAuthenticatedShell(user = user)
        }
    }
}

@Composable
private fun SitePulseAuthenticatedShell(user: FirebaseUser) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: SitePulseViewModel = viewModel(
        key = user.uid,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                SitePulseViewModel(
                    repository = SitePulseRepository(db),
                    aiService = SiteAiService(),
                    ipCameraClient = IpCameraClient(),
                    currentUserId = user.uid
                )
            }
        }
    )

    val logsState by viewModel.logsState.collectAsStateWithLifecycle()
    val camerasState by viewModel.camerasState.collectAsStateWithLifecycle()
    val scansState by viewModel.scansState.collectAsStateWithLifecycle()
    val cctvAnalysisState by viewModel.cctvAnalysisState.collectAsStateWithLifecycle()
    val wastageAuditState by viewModel.wastageAuditState.collectAsStateWithLifecycle()
    val primaryFrame by viewModel.primaryFrame.collectAsStateWithLifecycle()
    val comparisonFrame by viewModel.comparisonFrame.collectAsStateWithLifecycle()
    val lastFrameTimestamp by viewModel.lastFrameTimestamp.collectAsStateWithLifecycle()
    val isFetchingIpFrame by viewModel.isFetchingIpFrame.collectAsStateWithLifecycle()
    val isPollingIpFeed by viewModel.isPollingIpFeed.collectAsStateWithLifecycle()
    val ipFeedError by viewModel.ipFeedError.collectAsStateWithLifecycle()
    val isSavingScan by viewModel.isSavingScan.collectAsStateWithLifecycle()
    val userMessage by viewModel.userMessage.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableStateOf(SitePulseTab.OVERVIEW) }
    var showLogDialog by remember { mutableStateOf(false) }
    var editingLog by remember { mutableStateOf<MaterialLog?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(userMessage) {
        val msg = userMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearMessage()
        }
    }

    if (currentTab != SitePulseTab.OVERVIEW) {
        BackHandler {
            currentTab = SitePulseTab.OVERVIEW
        }
    }

    val camerasCount = (camerasState as? UiState.Success)?.data?.size ?: 0
    val scansCount = (scansState as? UiState.Success)?.data?.size ?: 0

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useNavigationRail) {
                    NavigationBar(
                        windowInsets = WindowInsets.navigationBars,
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        SitePulseTab.entries.forEach { tab ->
                            val selected = tab == currentTab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(id = tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(id = tab.labelRes)) },
                                modifier = Modifier.testTag("nav_${tab.route}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavigationRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        SitePulseTab.entries.forEach { tab ->
                            val selected = tab == currentTab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(id = tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(id = tab.labelRes)) },
                                modifier = Modifier.testTag("rail_${tab.route}")
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    when (currentTab) {
                        SitePulseTab.OVERVIEW -> {
                            OverviewScreen(
                                logsState = logsState,
                                camerasCount = camerasCount,
                                scansCount = scansCount,
                                auditState = wastageAuditState,
                                onNavigateToCctv = { currentTab = SitePulseTab.CCTV },
                                onOpenAddLog = {
                                    editingLog = null
                                    showLogDialog = true
                                },
                                onRunWastageAudit = { viewModel.runWastageAudit(it) }
                            )
                        }

                        SitePulseTab.CCTV -> {
                            CctvMonitorScreen(
                                camerasState = camerasState,
                                primaryFrame = primaryFrame,
                                comparisonFrame = comparisonFrame,
                                lastFrameTimestamp = lastFrameTimestamp,
                                isFetchingIpFrame = isFetchingIpFrame,
                                isPollingIpFeed = isPollingIpFeed,
                                ipFeedError = ipFeedError,
                                analysisState = cctvAnalysisState,
                                isSavingScan = isSavingScan,
                                onSetPrimaryFrame = { bmp, label -> viewModel.setPrimaryFrame(bmp, label) },
                                onSetComparisonFrame = { bmp, label -> viewModel.setComparisonFrame(bmp, label) },
                                onFetchIpOnce = { url, u, p -> viewModel.fetchIpSnapshotOnce(url, u, p) },
                                onToggleIpPolling = { url, u, p, interval ->
                                    viewModel.toggleIpPolling(url, u, p, interval)
                                },
                                onAnalyzeFrames = { cam, zone, tracked, compare ->
                                    viewModel.analyzeCurrentCctvFrames(cam, zone, tracked, compare)
                                },
                                onSaveAnalysis = { withLogs -> viewModel.saveCurrentVisionAnalysis(withLogs) },
                                onAddCamera = { name, zone, feedType, url, tracked, interval, done ->
                                    viewModel.addCamera(name, zone, feedType, url, tracked, interval, done)
                                },
                                onDeleteCamera = { viewModel.deleteCamera(it) }
                            )
                        }

                        SitePulseTab.LOGS -> {
                            MaterialLogsScreen(
                                logsState = logsState,
                                onOpenAddLog = {
                                    editingLog = null
                                    showLogDialog = true
                                },
                                onEditLog = { log ->
                                    editingLog = log
                                    showLogDialog = true
                                },
                                onDeleteLog = { viewModel.deleteMaterialLog(it) }
                            )
                        }

                        SitePulseTab.REPORTS -> {
                            ReportsAndSiteScreen(
                                userDisplayName = user.displayName,
                                userEmail = user.email,
                                scansState = scansState,
                                onDeleteScan = { viewModel.deleteCctvScan(it) },
                                onSignOut = {
                                    viewModel.stopIpPolling()
                                    signOutUser(credentialManager, scope)
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showLogDialog) {
        AddEditMaterialLogDialog(
            editingLog = editingLog,
            onDismiss = {
                showLogDialog = false
                editingLog = null
            },
            onSave = { editId, name, cat, unit, dateKey, zone, alloc, used, wasted, cost, notes ->
                viewModel.saveMaterialLog(
                    editingLogId = editId,
                    materialName = name,
                    category = cat,
                    unit = unit,
                    dateKey = dateKey,
                    zone = zone,
                    allocatedQty = alloc,
                    usedQty = used,
                    wastedQty = wasted,
                    unitCost = cost,
                    notes = notes,
                    onDone = {
                        showLogDialog = false
                        editingLog = null
                    }
                )
            }
        )
    }
}
