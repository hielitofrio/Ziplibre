package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.archive.ArchiveEngine
import com.example.archive.ArchiveEntryInfo
import com.example.archive.ArchiveFormat
import com.example.archive.CompressionProgress
import com.example.archive.CompressionResult
import com.example.archive.CompressionStrength
import com.example.archive.ExtractionResult
import com.example.archive.FormatUtils
import com.example.archive.IntegrityCheckState
import com.example.archive.OpenedArchiveInfo
import com.example.archive.ShareHelper
import com.example.archive.SourceItem
import com.example.archive.SplitOption
import com.example.archive.ThemeMode
import com.example.archive.WrongPasswordException
import com.example.data.ArchiveHistoryEntity
import com.example.data.ArchiveHistoryRepository
import com.example.data.PreferencesRepository
import com.example.data.UserPreferences
import com.example.data.ZipLibreDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

enum class AppTab {
    HOME,
    COMPRESS,
    EXTRACT,
    HISTORY
}

enum class HistoryFilter(val label: String) {
    ALL("Todos"),
    COMPRESSED("Comprimidos"),
    EXTRACTED("Extraídos"),
    ZIP("ZIP / CBZ"),
    ZLB("ZLB"),
    TAR_GZ("TAR / XZ / GZ")
}

data class PasswordPromptState(
    val archiveName: String,
    val error: String? = null,
    val purpose: PasswordPurpose = PasswordPurpose.EXTRACT_ALL,
    val pendingEntry: ArchiveEntryInfo? = null,
    val pendingTreeUri: Uri? = null,
    val pendingSelectedPaths: Set<String>? = null
)

enum class PasswordPurpose {
    UNLOCK_ARCHIVE,
    EXTRACT_ALL,
    EXTRACT_SINGLE,
    VERIFY
}

data class ZipLibreUiState(
    val activeTab: AppTab = AppTab.HOME,
    // Compress state
    val selectedItems: List<SourceItem> = emptyList(),
    val archiveName: String = FormatUtils.defaultArchiveName(),
    val selectedFormat: ArchiveFormat = ArchiveFormat.ZIP,
    val selectedStrength: CompressionStrength = CompressionStrength.NORMAL,
    val usePassword: Boolean = false,
    val password: String = "",
    val splitOption: SplitOption = SplitOption.NONE,
    val deleteOriginalsAfterCompress: Boolean = false,
    val advancedExpanded: Boolean = false,
    val compressionResult: CompressionResult? = null,
    // Extract / Browser state
    val openedArchive: OpenedArchiveInfo? = null,
    val currentBrowserPath: String = "",
    val browserSearchQuery: String = "",
    val selectedEntryPaths: Set<String> = emptySet(),
    val integrityState: IntegrityCheckState = IntegrityCheckState.Idle,
    val extractionResult: ExtractionResult? = null,
    val pendingExtractSelection: Set<String>? = null,
    val passwordPrompt: PasswordPromptState? = null,
    // Shared operation progress / messaging
    val isLoadingArchive: Boolean = false,
    val activeProgress: CompressionProgress? = null,
    val snackbarMessage: String? = null,
    // History filter
    val historyFilter: HistoryFilter = HistoryFilter.ALL
) {
    val totalSelectedBytes: Long
        get() = selectedItems.sumOf { it.sizeBytes.coerceAtLeast(0L) }
}

class ZipLibreViewModel(application: Application) : AndroidViewModel(application) {
    private val engine = ArchiveEngine(application.applicationContext)
    private val database = ZipLibreDatabase.getInstance(application.applicationContext)
    private val historyRepo = ArchiveHistoryRepository(database.historyDao())
    private val prefsRepo = PreferencesRepository(application.applicationContext)

    private val _uiState = MutableStateFlow(ZipLibreUiState())
    val uiState: StateFlow<ZipLibreUiState> = _uiState.asStateFlow()

    val history: StateFlow<List<ArchiveHistoryEntity>> = historyRepo.history
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val preferences: StateFlow<UserPreferences> = prefsRepo.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferences())

    private var activeJob: Job? = null
    private var prefsInitialized = false

    init {
        viewModelScope.launch {
            prefsRepo.preferences.collect { prefs ->
                if (!prefsInitialized) {
                    prefsInitialized = true
                    _uiState.update {
                        it.copy(
                            selectedFormat = prefs.defaultFormat,
                            selectedStrength = prefs.defaultStrength
                        )
                    }
                }
            }
        }
    }

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun showMessage(msg: String) {
        _uiState.update { it.copy(snackbarMessage = msg) }
    }

    // ---------- COMPRESS FLOW ----------

    fun addDocumentUris(uris: List<Uri>, navigateToCompress: Boolean = true) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            runCatching { engine.resolveDocumentItems(uris) }
                .onSuccess { newItems ->
                    _uiState.update { state ->
                        val existingIds = state.selectedItems.mapTo(mutableSetOf()) { it.id }
                        val merged = state.selectedItems + newItems.filter { it.id !in existingIds }
                        val suggestedName = if (state.selectedItems.isEmpty() && newItems.size == 1) {
                            newItems.first().displayName.substringBeforeLast('.').ifBlank { state.archiveName }
                        } else {
                            state.archiveName
                        }
                        val adjustedFormat = resolveEffectiveFormat(state.selectedFormat, merged.size)
                        state.copy(
                            selectedItems = merged,
                            archiveName = suggestedName,
                            selectedFormat = adjustedFormat,
                            activeTab = if (navigateToCompress) AppTab.COMPRESS else state.activeTab
                        )
                    }
                    val currentFormat = _uiState.value.selectedFormat
                    if (newItems.size > 1 && preferences.value.defaultFormat == ArchiveFormat.GZ &&
                        currentFormat == ArchiveFormat.TAR_GZ
                    ) {
                        showMessage("Se cambió a TAR.GZ para incluir varios archivos.")
                    } else if (newItems.size > 1 && preferences.value.defaultFormat == ArchiveFormat.XZ &&
                        currentFormat == ArchiveFormat.TAR_XZ
                    ) {
                        showMessage("Se cambió a TAR.XZ para incluir varios archivos.")
                    }
                }
                .onFailure {
                    showMessage("No se pudieron cargar algunos archivos.")
                }
        }
    }

    fun addFolderTree(treeUri: Uri, navigateToCompress: Boolean = true) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingArchive = true) }
            runCatching { engine.resolveFolderItems(treeUri) }
                .onSuccess { (folderName, items) ->
                    if (items.isEmpty()) {
                        _uiState.update { it.copy(isLoadingArchive = false) }
                        showMessage("La carpeta seleccionada está vacía.")
                        return@onSuccess
                    }
                    _uiState.update { state ->
                        val existingIds = state.selectedItems.mapTo(mutableSetOf()) { it.id }
                        val merged = state.selectedItems + items.filter { it.id !in existingIds }
                        val adjustedFormat = resolveEffectiveFormat(state.selectedFormat, merged.size)
                        state.copy(
                            isLoadingArchive = false,
                            selectedItems = merged,
                            archiveName = if (state.selectedItems.isEmpty()) folderName else state.archiveName,
                            selectedFormat = adjustedFormat,
                            activeTab = if (navigateToCompress) AppTab.COMPRESS else state.activeTab
                        )
                    }
                    showMessage("${items.size} archivos añadidos desde «$folderName»")
                }
                .onFailure {
                    _uiState.update { it.copy(isLoadingArchive = false) }
                    showMessage("No se pudo leer la carpeta seleccionada.")
                }
        }
    }

    fun removeSourceItem(id: String) {
        _uiState.update { state ->
            state.copy(selectedItems = state.selectedItems.filterNot { it.id == id })
        }
    }

    fun clearSelectedItems() {
        _uiState.update {
            it.copy(
                selectedItems = emptyList(),
                archiveName = FormatUtils.defaultArchiveName()
            )
        }
    }

    fun updateArchiveName(name: String) {
        _uiState.update { it.copy(archiveName = name) }
    }

    fun selectFormat(format: ArchiveFormat) {
        _uiState.update { state ->
            state.copy(
                selectedFormat = format,
                usePassword = if (format.supportsPassword) state.usePassword else false,
                splitOption = if (format.supportsSplit) state.splitOption else SplitOption.NONE
            )
        }
    }

    fun selectStrength(strength: CompressionStrength) {
        _uiState.update { it.copy(selectedStrength = strength) }
    }

    fun toggleUsePassword(enabled: Boolean) {
        _uiState.update { it.copy(usePassword = enabled) }
    }

    fun updatePassword(password: String) {
        _uiState.update { it.copy(password = password) }
    }

    fun selectSplitOption(option: SplitOption) {
        _uiState.update { it.copy(splitOption = option) }
    }

    fun toggleDeleteOriginals(enabled: Boolean) {
        _uiState.update { it.copy(deleteOriginalsAfterCompress = enabled) }
    }

    fun toggleAdvancedOptions() {
        _uiState.update { it.copy(advancedExpanded = !it.advancedExpanded) }
    }

    private fun resolveEffectiveFormat(format: ArchiveFormat, itemCount: Int): ArchiveFormat {
        if (itemCount <= 1 || format.supportsMultiFile) return format
        return when (format) {
            ArchiveFormat.XZ -> ArchiveFormat.TAR_XZ
            ArchiveFormat.GZ -> ArchiveFormat.TAR_GZ
            else -> format
        }
    }

    fun startCompression() {
        val state = _uiState.value
        if (state.selectedItems.isEmpty()) {
            showMessage("Añade al menos un archivo o carpeta primero.")
            return
        }
        if (state.usePassword && state.selectedFormat.supportsPassword && state.password.isBlank()) {
            showMessage("Escribe una contraseña o desactiva la protección.")
            return
        }

        val effectiveFormat = resolveEffectiveFormat(state.selectedFormat, state.selectedItems.size)
        val effectivePassword = if (effectiveFormat.supportsPassword && state.usePassword) state.password else ""
        val effectiveSplit = if (effectiveFormat.supportsSplit) state.splitOption else SplitOption.NONE

        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            try {
                val result = engine.compress(
                    items = state.selectedItems,
                    outputBaseName = state.archiveName,
                    format = effectiveFormat,
                    strength = state.selectedStrength,
                    password = effectivePassword,
                    splitOption = effectiveSplit,
                    deleteOriginals = state.deleteOriginalsAfterCompress,
                    onProgress = { progress ->
                        _uiState.update { it.copy(activeProgress = progress) }
                    }
                )
                historyRepo.record(
                    ArchiveHistoryEntity(
                        displayName = result.displayName,
                        formatName = result.format.label,
                        operationType = ArchiveHistoryEntity.OPERATION_COMPRESSED,
                        originalSizeBytes = result.originalSizeBytes,
                        resultSizeBytes = result.compressedSizeBytes,
                        entryCount = result.itemCount,
                        isEncrypted = result.isEncrypted,
                        localPath = result.primaryFile.absolutePath,
                        destinationLabel = result.savedDisplayPath
                    )
                )
                _uiState.update {
                    it.copy(
                        activeProgress = null,
                        compressionResult = result
                    )
                }
            } catch (_: CancellationException) {
                _uiState.update { it.copy(activeProgress = null) }
                showMessage("Compresión cancelada.")
            } catch (e: Exception) {
                _uiState.update { it.copy(activeProgress = null) }
                showMessage("Error al comprimir: ${e.localizedMessage ?: "inténtalo de nuevo"}")
            }
        }
    }

    fun cancelActiveOperation() {
        activeJob?.cancel()
        activeJob = null
        _uiState.update { it.copy(activeProgress = null) }
    }

    fun dismissCompressionResult() {
        _uiState.update { it.copy(compressionResult = null) }
    }

    fun resetCompressAfterSuccess() {
        _uiState.update {
            it.copy(
                compressionResult = null,
                selectedItems = emptyList(),
                archiveName = FormatUtils.defaultArchiveName(),
                password = "",
                usePassword = false,
                splitOption = SplitOption.NONE,
                deleteOriginalsAfterCompress = false
            )
        }
    }

    fun shareCompressionResult(result: CompressionResult) {
        ShareHelper.shareFiles(
            getApplication(),
            result.allVolumeFiles,
            "Compartir ${result.displayName}"
        )
    }

    fun saveResultToUri(file: File, destinationUri: Uri) {
        viewModelScope.launch {
            runCatching { engine.copyFileToUri(file, destinationUri) }
                .onSuccess { showMessage("Archivo guardado correctamente.") }
                .onFailure { showMessage("No se pudo guardar el archivo.") }
        }
    }

    fun saveVolumesToTree(files: List<File>, treeUri: Uri) {
        viewModelScope.launch {
            runCatching { engine.copyVolumesToTree(files, treeUri) }
                .onSuccess { count -> showMessage("$count partes guardadas correctamente.") }
                .onFailure { showMessage("No se pudieron guardar las partes.") }
        }
    }

    fun inspectCompressionResult(result: CompressionResult) {
        val password = if (result.isEncrypted) _uiState.value.password else ""
        _uiState.update { it.copy(compressionResult = null) }
        openLocalArchive(result.primaryFile, result.displayName, result.format, password)
    }

    // ---------- EXTRACT / BROWSER FLOW ----------

    fun openArchiveFromUri(uri: Uri) {
        val previousFile = _uiState.value.openedArchive?.localFile
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingArchive = true,
                    activeTab = AppTab.EXTRACT,
                    integrityState = IntegrityCheckState.Idle,
                    browserSearchQuery = "",
                    currentBrowserPath = "",
                    selectedEntryPaths = emptySet()
                )
            }
            runCatching { engine.openArchiveFromUri(uri) }
                .onSuccess { info ->
                    if (previousFile != null && previousFile != info.localFile) {
                        engine.deleteCachedOpenCopy(previousFile)
                    }
                    _uiState.update {
                        it.copy(
                            isLoadingArchive = false,
                            openedArchive = info,
                            activeTab = AppTab.EXTRACT
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update { it.copy(isLoadingArchive = false) }
                    showMessage(e.localizedMessage ?: "No se pudo abrir este archivo comprimido.")
                }
        }
    }

    fun openLocalArchive(
        file: File,
        displayName: String = file.name,
        format: ArchiveFormat? = null,
        password: String = ""
    ) {
        if (!file.exists()) {
            showMessage("El archivo ya no está disponible en la caché.")
            return
        }
        val previousFile = _uiState.value.openedArchive?.localFile
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingArchive = true,
                    activeTab = AppTab.EXTRACT,
                    integrityState = IntegrityCheckState.Idle,
                    browserSearchQuery = "",
                    currentBrowserPath = "",
                    selectedEntryPaths = emptySet()
                )
            }
            runCatching { engine.openLocalArchive(file, null, displayName, format, password) }
                .onSuccess { info ->
                    if (previousFile != null && previousFile != info.localFile) {
                        engine.deleteCachedOpenCopy(previousFile)
                    }
                    _uiState.update {
                        it.copy(
                            isLoadingArchive = false,
                            openedArchive = info,
                            activeTab = AppTab.EXTRACT
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update { it.copy(isLoadingArchive = false) }
                    showMessage(e.localizedMessage ?: "No se pudo abrir este archivo.")
                }
        }
    }

    fun closeOpenedArchive() {
        val currentFile = _uiState.value.openedArchive?.localFile
        engine.deleteCachedOpenCopy(currentFile)
        _uiState.update {
            it.copy(
                openedArchive = null,
                currentBrowserPath = "",
                browserSearchQuery = "",
                selectedEntryPaths = emptySet(),
                integrityState = IntegrityCheckState.Idle
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        engine.deleteCachedOpenCopy(_uiState.value.openedArchive?.localFile)
    }

    fun navigateBrowserTo(path: String) {
        _uiState.update {
            it.copy(
                currentBrowserPath = path.trim('/'),
                selectedEntryPaths = emptySet()
            )
        }
    }

    fun navigateBrowserUp(): Boolean {
        val current = _uiState.value.currentBrowserPath
        if (current.isEmpty()) return false
        val parent = current.substringBeforeLast('/', "")
        _uiState.update { it.copy(currentBrowserPath = parent, selectedEntryPaths = emptySet()) }
        return true
    }

    fun updateBrowserSearch(query: String) {
        _uiState.update { it.copy(browserSearchQuery = query) }
    }

    fun toggleEntrySelection(path: String) {
        _uiState.update { state ->
            val updated = state.selectedEntryPaths.toMutableSet()
            if (!updated.add(path)) updated.remove(path)
            state.copy(selectedEntryPaths = updated)
        }
    }

    fun clearEntrySelection() {
        _uiState.update { it.copy(selectedEntryPaths = emptySet()) }
    }

    fun prepareExtractPaths(selectedOnly: Boolean) {
        val state = _uiState.value
        val paths = if (selectedOnly && state.selectedEntryPaths.isNotEmpty()) {
            state.selectedEntryPaths
        } else null
        _uiState.update { it.copy(pendingExtractSelection = paths) }
    }

    fun extractToPublicDownloads(
        selectedOnly: Boolean = false,
        selectedPathsOverride: Set<String>? = null,
        passwordOverride: String? = null
    ) {
        val state = _uiState.value
        val archive = state.openedArchive ?: return
        val selectedPaths = selectedPathsOverride ?: if (selectedOnly && state.selectedEntryPaths.isNotEmpty()) {
            state.selectedEntryPaths
        } else null
        val password = passwordOverride ?: archive.activePassword

        if (archive.isEncrypted && password.isEmpty()) {
            _uiState.update {
                it.copy(
                    passwordPrompt = PasswordPromptState(
                        archiveName = archive.displayName,
                        purpose = PasswordPurpose.EXTRACT_ALL,
                        pendingTreeUri = null,
                        pendingSelectedPaths = selectedPaths
                    )
                )
            }
            return
        }

        _uiState.update { it.copy(pendingExtractSelection = null) }
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            try {
                val result = engine.extractToPublicDownloads(
                    archive = archive,
                    selectedPaths = selectedPaths,
                    password = password,
                    onProgress = { progress ->
                        _uiState.update { it.copy(activeProgress = progress) }
                    }
                )
                historyRepo.record(
                    ArchiveHistoryEntity(
                        displayName = archive.displayName,
                        formatName = archive.format.label,
                        operationType = ArchiveHistoryEntity.OPERATION_EXTRACTED,
                        originalSizeBytes = archive.archiveSizeBytes,
                        resultSizeBytes = result.extractedBytes,
                        entryCount = result.extractedFileCount,
                        isEncrypted = archive.isEncrypted,
                        localPath = archive.localFile.absolutePath,
                        destinationLabel = result.destinationLabel
                    )
                )
                _uiState.update {
                    it.copy(
                        activeProgress = null,
                        extractionResult = result,
                        selectedEntryPaths = emptySet(),
                        openedArchive = it.openedArchive?.copy(activePassword = password)
                    )
                }
            } catch (_: WrongPasswordException) {
                _uiState.update {
                    it.copy(
                        activeProgress = null,
                        passwordPrompt = PasswordPromptState(
                            archiveName = archive.displayName,
                            error = "Contraseña incorrecta. Inténtalo de nuevo.",
                            purpose = PasswordPurpose.EXTRACT_ALL,
                            pendingTreeUri = null,
                            pendingSelectedPaths = selectedPaths
                        )
                    )
                }
            } catch (_: CancellationException) {
                _uiState.update { it.copy(activeProgress = null) }
                showMessage("Extracción cancelada.")
            } catch (e: Exception) {
                _uiState.update { it.copy(activeProgress = null) }
                showMessage("Error al extraer: ${e.localizedMessage ?: "archivo no válido"}")
            }
        }
    }

    fun extractToDestination(treeUri: Uri, passwordOverride: String? = null) {
        val state = _uiState.value
        val archive = state.openedArchive ?: return
        val selectedPaths = state.pendingExtractSelection
        val password = passwordOverride ?: archive.activePassword

        if (archive.isEncrypted && password.isEmpty()) {
            _uiState.update {
                it.copy(
                    passwordPrompt = PasswordPromptState(
                        archiveName = archive.displayName,
                        purpose = PasswordPurpose.EXTRACT_ALL,
                        pendingTreeUri = treeUri,
                        pendingSelectedPaths = selectedPaths
                    )
                )
            }
            return
        }

        _uiState.update { it.copy(pendingExtractSelection = null) }
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            try {
                val result = engine.extractToTree(
                    archive = archive,
                    destinationTreeUri = treeUri,
                    selectedPaths = selectedPaths,
                    password = password,
                    onProgress = { progress ->
                        _uiState.update { it.copy(activeProgress = progress) }
                    }
                )
                historyRepo.record(
                    ArchiveHistoryEntity(
                        displayName = archive.displayName,
                        formatName = archive.format.label,
                        operationType = ArchiveHistoryEntity.OPERATION_EXTRACTED,
                        originalSizeBytes = archive.archiveSizeBytes,
                        resultSizeBytes = result.extractedBytes,
                        entryCount = result.extractedFileCount,
                        isEncrypted = archive.isEncrypted,
                        localPath = archive.localFile.absolutePath,
                        destinationLabel = result.destinationLabel
                    )
                )
                _uiState.update {
                    it.copy(
                        activeProgress = null,
                        extractionResult = result,
                        selectedEntryPaths = emptySet(),
                        openedArchive = it.openedArchive?.copy(activePassword = password)
                    )
                }
            } catch (_: WrongPasswordException) {
                _uiState.update {
                    it.copy(
                        activeProgress = null,
                        passwordPrompt = PasswordPromptState(
                            archiveName = archive.displayName,
                            error = "Contraseña incorrecta. Inténtalo de nuevo.",
                            purpose = PasswordPurpose.EXTRACT_ALL,
                            pendingTreeUri = treeUri,
                            pendingSelectedPaths = selectedPaths
                        )
                    )
                }
            } catch (_: CancellationException) {
                _uiState.update { it.copy(activeProgress = null) }
                showMessage("Extracción cancelada.")
            } catch (e: Exception) {
                _uiState.update { it.copy(activeProgress = null) }
                showMessage("Error al extraer: ${e.localizedMessage ?: "archivo no válido"}")
            }
        }
    }

    fun openSingleArchiveEntry(entry: ArchiveEntryInfo, passwordOverride: String? = null) {
        val archive = _uiState.value.openedArchive ?: return
        val password = passwordOverride ?: archive.activePassword
        if (entry.isEncrypted && password.isEmpty()) {
            _uiState.update {
                it.copy(
                    passwordPrompt = PasswordPromptState(
                        archiveName = archive.displayName,
                        purpose = PasswordPurpose.EXTRACT_SINGLE,
                        pendingEntry = entry
                    )
                )
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingArchive = true) }
            try {
                val extracted = engine.extractSingleEntryToCache(archive, entry, password)
                _uiState.update {
                    it.copy(
                        isLoadingArchive = false,
                        openedArchive = it.openedArchive?.copy(activePassword = password)
                    )
                }
                ShareHelper.openFile(getApplication(), extracted)
            } catch (_: WrongPasswordException) {
                _uiState.update {
                    it.copy(
                        isLoadingArchive = false,
                        passwordPrompt = PasswordPromptState(
                            archiveName = archive.displayName,
                            error = "Contraseña incorrecta. Inténtalo de nuevo.",
                            purpose = PasswordPurpose.EXTRACT_SINGLE,
                            pendingEntry = entry
                        )
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoadingArchive = false) }
                showMessage("No se pudo abrir ${entry.name}: ${e.localizedMessage ?: ""}")
            }
        }
    }

    fun verifyOpenedArchive(passwordOverride: String? = null) {
        val archive = _uiState.value.openedArchive ?: return
        val password = passwordOverride ?: archive.activePassword
        if (archive.isEncrypted && password.isEmpty()) {
            _uiState.update {
                it.copy(
                    passwordPrompt = PasswordPromptState(
                        archiveName = archive.displayName,
                        purpose = PasswordPurpose.VERIFY
                    )
                )
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(integrityState = IntegrityCheckState.Checking) }
            val result = engine.verifyIntegrity(archive, password)
            _uiState.update {
                it.copy(
                    integrityState = result,
                    openedArchive = if (result is IntegrityCheckState.Valid) {
                        it.openedArchive?.copy(activePassword = password)
                    } else it.openedArchive
                )
            }
        }
    }

    fun requestUnlockArchive() {
        val archive = _uiState.value.openedArchive ?: return
        _uiState.update {
            it.copy(
                passwordPrompt = PasswordPromptState(
                    archiveName = archive.displayName,
                    purpose = PasswordPurpose.UNLOCK_ARCHIVE
                )
            )
        }
    }

    private fun unlockOpenedArchive(inputPassword: String) {
        val archive = _uiState.value.openedArchive ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingArchive = true) }
            try {
                val unlocked = engine.openLocalArchive(
                    file = archive.localFile,
                    sourceUri = archive.sourceUri,
                    displayName = archive.displayName,
                    format = archive.format,
                    password = inputPassword
                )
                _uiState.update {
                    it.copy(
                        isLoadingArchive = false,
                        openedArchive = unlocked,
                        currentBrowserPath = "",
                        browserSearchQuery = "",
                        selectedEntryPaths = emptySet()
                    )
                }
            } catch (_: WrongPasswordException) {
                _uiState.update {
                    it.copy(
                        isLoadingArchive = false,
                        passwordPrompt = PasswordPromptState(
                            archiveName = archive.displayName,
                            error = "Contraseña incorrecta. Inténtalo de nuevo.",
                            purpose = PasswordPurpose.UNLOCK_ARCHIVE
                        )
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoadingArchive = false) }
                showMessage("No se pudo desbloquear el archivo: ${e.localizedMessage ?: "inténtalo de nuevo"}")
            }
        }
    }

    fun submitPassword(inputPassword: String) {
        val prompt = _uiState.value.passwordPrompt ?: return
        _uiState.update { it.copy(passwordPrompt = null) }
        when (prompt.purpose) {
            PasswordPurpose.UNLOCK_ARCHIVE -> unlockOpenedArchive(inputPassword)

            PasswordPurpose.EXTRACT_ALL -> {
                val tree = prompt.pendingTreeUri
                if (tree != null) {
                    _uiState.update { it.copy(pendingExtractSelection = prompt.pendingSelectedPaths) }
                    extractToDestination(tree, inputPassword)
                } else {
                    extractToPublicDownloads(
                        selectedOnly = prompt.pendingSelectedPaths != null,
                        selectedPathsOverride = prompt.pendingSelectedPaths,
                        passwordOverride = inputPassword
                    )
                }
            }

            PasswordPurpose.EXTRACT_SINGLE -> {
                val entry = prompt.pendingEntry ?: return
                openSingleArchiveEntry(entry, inputPassword)
            }

            PasswordPurpose.VERIFY -> verifyOpenedArchive(inputPassword)
        }
    }

    fun dismissPasswordPrompt() {
        _uiState.update { it.copy(passwordPrompt = null, pendingExtractSelection = null) }
    }

    fun dismissExtractionResult() {
        _uiState.update { it.copy(extractionResult = null) }
    }

    fun shareOpenedArchive() {
        val archive = _uiState.value.openedArchive ?: return
        ShareHelper.shareFiles(getApplication(), listOf(archive.localFile), "Compartir ${archive.displayName}")
    }

    // ---------- HISTORY & SETTINGS ----------

    fun selectHistoryFilter(filter: HistoryFilter) {
        _uiState.update { it.copy(historyFilter = filter) }
    }

    fun deleteHistoryEntry(id: Long) {
        viewModelScope.launch { historyRepo.delete(id) }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            historyRepo.clearAll()
            showMessage("Historial limpiado.")
        }
    }

    fun shareHistoryEntry(entry: ArchiveHistoryEntity) {
        val path = entry.localPath ?: run {
            showMessage("Archivo no disponible para compartir.")
            return
        }
        val file = File(path)
        if (!file.exists()) {
            showMessage("El archivo ya no se encuentra en la caché.")
            return
        }
        ShareHelper.shareFiles(getApplication(), listOf(file), "Compartir ${entry.displayName}")
    }

    fun openHistoryEntry(entry: ArchiveHistoryEntity) {
        val path = entry.localPath ?: run {
            showMessage("Archivo no disponible en el dispositivo.")
            return
        }
        openLocalArchive(File(path), entry.displayName)
    }

    fun updateThemeMode(mode: ThemeMode) {
        viewModelScope.launch { prefsRepo.setThemeMode(mode) }
    }

    fun updateDefaultFormat(format: ArchiveFormat) {
        viewModelScope.launch {
            prefsRepo.setDefaultFormat(format)
            _uiState.update { it.copy(selectedFormat = format) }
        }
    }

    fun updateDefaultStrength(strength: CompressionStrength) {
        viewModelScope.launch {
            prefsRepo.setDefaultStrength(strength)
            _uiState.update { it.copy(selectedStrength = strength) }
        }
    }
}
