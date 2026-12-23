package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.archive.CompressionResult
import com.example.archive.FormatUtils
import com.example.archive.ThemeMode
import com.example.ui.AppTab
import com.example.ui.ZipLibreViewModel
import com.example.ui.components.CompressionResultDialog
import com.example.ui.components.ExtractionResultDialog
import com.example.ui.components.OperationProgressDialog
import com.example.ui.components.PasswordPromptDialog
import com.example.ui.screens.CompressScreen
import com.example.ui.screens.ExtractScreen
import com.example.ui.screens.HistorySettingsScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.theme.ZipLibreTheme

private data class NavDestination(
    val tab: AppTab,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val Destinations = listOf(
    NavDestination(AppTab.HOME, "Inicio", Icons.Rounded.Home, Icons.Outlined.Home, "nav_home"),
    NavDestination(AppTab.COMPRESS, "Comprimir", Icons.Rounded.Archive, Icons.Outlined.Archive, "nav_compress"),
    NavDestination(AppTab.EXTRACT, "Explorar", Icons.Rounded.FolderZip, Icons.Outlined.FolderZip, "nav_extract"),
    NavDestination(AppTab.HISTORY, "Historial", Icons.Rounded.History, Icons.Outlined.History, "nav_history")
)

class MainActivity : ComponentActivity() {
    private val viewModel: ZipLibreViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingArchiveIntent(intent)

        setContent {
            val prefs by viewModel.preferences.collectAsStateWithLifecycle()
            val darkTheme = when (prefs.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            ZipLibreTheme(darkTheme = darkTheme) {
                ZipLibreApp(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingArchiveIntent(intent)
    }

    private fun handleIncomingArchiveIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            intent.data?.let { uri ->
                viewModel.openArchiveFromUri(uri)
            }
        }
    }
}

@Composable
private fun ZipLibreApp(viewModel: ZipLibreViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var pendingSaveResult by remember { mutableStateOf<CompressionResult?>(null) }
    var pendingSaveVolumes by remember { mutableStateOf<CompressionResult?>(null) }

    // Zero-permission Storage Access Framework launchers
    val pickFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.addDocumentUris(uris, navigateToCompress = true)
        }
    }

    val pickFolderToCompressLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        treeUri?.let { viewModel.addFolderTree(it, navigateToCompress = true) }
    }

    val openArchiveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.openArchiveFromUri(it) }
    }

    val extractDestinationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        treeUri?.let { viewModel.extractToDestination(it) }
    }

    val saveArchiveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { destUri ->
        val result = pendingSaveResult
        pendingSaveResult = null
        if (destUri != null && result != null) {
            viewModel.saveResultToUri(result.primaryFile, destUri)
        }
    }

    val saveVolumesTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        val result = pendingSaveVolumes
        pendingSaveVolumes = null
        if (treeUri != null && result != null) {
            viewModel.saveVolumesToTree(result.allVolumeFiles, treeUri)
        }
    }

    // Back gesture handling for nested archive navigation and secondary tabs
    BackHandler(enabled = state.activeTab != AppTab.HOME || state.currentBrowserPath.isNotEmpty()) {
        when {
            state.activeTab == AppTab.EXTRACT && state.navigateBrowserUpHandled(viewModel) -> Unit
            state.activeTab != AppTab.HOME -> viewModel.selectTab(AppTab.HOME)
        }
    }

    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearSnackbar()
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        windowInsets = WindowInsets.navigationBars,
                        tonalElevation = 0.dp
                    ) {
                        Destinations.forEach { dest ->
                            val selected = state.activeTab == dest.tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(dest.tab) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = dest.label
                                    )
                                },
                                label = { Text(dest.label, maxLines = 1) },
                                modifier = Modifier.testTag(dest.testTag)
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
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxHeight()
                            .windowInsetsPadding(WindowInsets.statusBars)
                    ) {
                        Destinations.forEach { dest ->
                            val selected = state.activeTab == dest.tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(dest.tab) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = dest.label
                                    )
                                },
                                label = { Text(dest.label, maxLines = 1) },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    when (state.activeTab) {
                        AppTab.HOME -> HomeScreen(
                            recentHistory = history,
                            onPickFilesToCompress = { pickFilesLauncher.launch(arrayOf("*/*")) },
                            onPickFolderToCompress = { pickFolderToCompressLauncher.launch(null) },
                            onPickArchiveToOpen = {
                                openArchiveLauncher.launch(
                                    arrayOf(
                                        "application/zip",
                                        "application/x-zip-compressed",
                                        "application/x-tar",
                                        "application/gzip",
                                        "application/x-gzip",
                                        "application/x-gtar",
                                        "application/x-compressed-tar",
                                        "application/octet-stream",
                                        "*/*"
                                    )
                                )
                            },
                            onGoToCompress = { viewModel.selectTab(AppTab.COMPRESS) },
                            onGoToSettings = { viewModel.selectTab(AppTab.HISTORY) },
                            onOpenHistoryEntry = viewModel::openHistoryEntry,
                            onShareHistoryEntry = viewModel::shareHistoryEntry
                        )

                        AppTab.COMPRESS -> CompressScreen(
                            state = state,
                            onAddFiles = { pickFilesLauncher.launch(arrayOf("*/*")) },
                            onAddFolder = { pickFolderToCompressLauncher.launch(null) },
                            onRemoveItem = viewModel::removeSourceItem,
                            onClearAll = viewModel::clearSelectedItems,
                            onArchiveNameChange = viewModel::updateArchiveName,
                            onSelectFormat = viewModel::selectFormat,
                            onSelectStrength = viewModel::selectStrength,
                            onTogglePassword = viewModel::toggleUsePassword,
                            onPasswordChange = viewModel::updatePassword,
                            onSelectSplit = viewModel::selectSplitOption,
                            onToggleAdvanced = viewModel::toggleAdvancedOptions,
                            onCompress = viewModel::startCompression
                        )

                        AppTab.EXTRACT -> ExtractScreen(
                            state = state,
                            recentHistory = history,
                            onPickArchive = { openArchiveLauncher.launch(arrayOf("*/*")) },
                            onCloseArchive = viewModel::closeOpenedArchive,
                            onNavigateToFolder = viewModel::navigateBrowserTo,
                            onNavigateUp = { viewModel.navigateBrowserUp() },
                            onSearchChange = viewModel::updateBrowserSearch,
                            onToggleEntrySelection = viewModel::toggleEntrySelection,
                            onClearSelection = viewModel::clearEntrySelection,
                            onExtractAll = {
                                viewModel.prepareExtractPaths(selectedOnly = false)
                                extractDestinationLauncher.launch(null)
                            },
                            onExtractSelected = {
                                viewModel.prepareExtractPaths(selectedOnly = true)
                                extractDestinationLauncher.launch(null)
                            },
                            onVerifyIntegrity = { viewModel.verifyOpenedArchive() },
                            onShareArchive = viewModel::shareOpenedArchive,
                            onOpenSingleEntry = { entry -> viewModel.openSingleArchiveEntry(entry) },
                            onOpenHistoryEntry = viewModel::openHistoryEntry,
                            onShareHistoryEntry = viewModel::shareHistoryEntry
                        )

                        AppTab.HISTORY -> HistorySettingsScreen(
                            history = history,
                            filter = state.historyFilter,
                            preferences = preferences,
                            onSelectFilter = viewModel::selectHistoryFilter,
                            onOpenEntry = viewModel::openHistoryEntry,
                            onShareEntry = viewModel::shareHistoryEntry,
                            onDeleteEntry = viewModel::deleteHistoryEntry,
                            onClearAll = viewModel::clearAllHistory,
                            onSelectTheme = viewModel::updateThemeMode,
                            onSelectDefaultFormat = viewModel::updateDefaultFormat,
                            onSelectDefaultStrength = viewModel::updateDefaultStrength
                        )
                    }
                }
            }
        }
    }

    // Active background progress dialog
    state.activeProgress?.let { progress ->
        OperationProgressDialog(
            progress = progress,
            onCancel = viewModel::cancelActiveOperation
        )
    }

    // Compression result dialog
    state.compressionResult?.let { result ->
        CompressionResultDialog(
            result = result,
            onShare = { viewModel.shareCompressionResult(result) },
            onSaveToDevice = {
                if (result.allVolumeFiles.size > 1) {
                    pendingSaveVolumes = result
                    saveVolumesTreeLauncher.launch(null)
                } else {
                    pendingSaveResult = result
                    val suggested = FormatUtils.sanitizeFileName(result.displayName)
                    saveArchiveLauncher.launch(suggested)
                }
            },
            onInspect = { viewModel.inspectCompressionResult(result) },
            onDone = { viewModel.resetCompressAfterSuccess() }
        )
    }

    // Extraction result dialog
    state.extractionResult?.let { result ->
        ExtractionResultDialog(
            result = result,
            onDone = viewModel::dismissExtractionResult
        )
    }

    // Password prompt dialog for encrypted ZIPs
    state.passwordPrompt?.let { prompt ->
        PasswordPromptDialog(
            prompt = prompt,
            onSubmit = viewModel::submitPassword,
            onDismiss = viewModel::dismissPasswordPrompt
        )
    }
}

private fun com.example.ui.ZipLibreUiState.navigateBrowserUpHandled(
    viewModel: ZipLibreViewModel
): Boolean = viewModel.navigateBrowserUp()
