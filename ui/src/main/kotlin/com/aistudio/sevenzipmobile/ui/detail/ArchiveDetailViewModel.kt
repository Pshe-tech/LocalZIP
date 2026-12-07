package com.aistudio.sevenzipmobile.ui.detail

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aistudio.sevenzipmobile.domain.model.ArchiveEntry
import com.aistudio.sevenzipmobile.domain.model.ArchiveError
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.model.ArchivePreviewContent
import com.aistudio.sevenzipmobile.domain.model.ArchiveResult
import com.aistudio.sevenzipmobile.domain.model.OperationProgress
import com.aistudio.sevenzipmobile.domain.repository.BackgroundArchiveScheduler
import com.aistudio.sevenzipmobile.domain.usecase.ListArchiveContentsUseCase
import com.aistudio.sevenzipmobile.domain.usecase.PreviewArchiveEntryUseCase
import com.aistudio.sevenzipmobile.domain.usecase.RecentArchivesUseCase
import com.aistudio.sevenzipmobile.ui.components.PasswordPromptPurpose
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DisplayArchiveNode(
    val fullPath: String,
    val name: String,
    val isDirectory: Boolean,
    val uncompressedSize: Long,
    val compressedSize: Long,
    val lastModifiedMillis: Long,
    val isEncrypted: Boolean,
)

sealed interface PreviewUiState {
    data object Hidden : PreviewUiState
    data class Loading(val entryPath: String, val fileName: String) : PreviewUiState
    data class Ready(val content: ArchivePreviewContent) : PreviewUiState
    data class Failed(val entryPath: String, val fileName: String, val error: ArchiveError) : PreviewUiState
}

data class ArchiveDetailUiState(
    val archiveUri: String = "",
    val archiveName: String = "",
    val format: ArchiveFormat? = null,
    val isLoading: Boolean = true,
    val needsPassword: Boolean = false,
    val passwordError: Boolean = false,
    val isVerifyingPassword: Boolean = false,
    val passwordPromptPurpose: PasswordPromptPurpose = PasswordPromptPurpose.OpenArchive,
    val isReadOnlyHeaderEncrypted: Boolean = false,
    val error: ArchiveError? = null,
    val allEntries: List<ArchiveEntry> = emptyList(),
    val visibleNodes: List<DisplayArchiveNode> = emptyList(),
    val currentFolder: String = "",
    val searchQuery: String = "",
    val isSelectionMode: Boolean = false,
    val selectedPaths: Set<String> = emptySet(),
    val isBulkDeleteDialogVisible: Boolean = false,
    val previewState: PreviewUiState = PreviewUiState.Hidden,
)

sealed interface DetailNavigationEvent {
    data class OpenProgress(val operationId: String, val operationTitle: String) : DetailNavigationEvent
}

private sealed interface PendingPasswordAction {
    data object LoadArchive : PendingPasswordAction
    data class PreviewEntry(val entryPath: String, val fileName: String) : PendingPasswordAction
    data class AddFiles(val fileUris: List<String>, val progressTitle: String) : PendingPasswordAction
    data class Extract(
        val destinationTreeUri: String,
        val selectedOnly: Boolean,
        val progressTitle: String,
    ) : PendingPasswordAction
    data class ExtractSingle(
        val entryPath: String,
        val destinationTreeUri: String,
        val progressTitle: String,
    ) : PendingPasswordAction
    data class DeleteEntries(val progressTitle: String) : PendingPasswordAction
}

@HiltViewModel
class ArchiveDetailViewModel @Inject constructor(
    private val listArchiveContentsUseCase: ListArchiveContentsUseCase,
    private val previewArchiveEntryUseCase: PreviewArchiveEntryUseCase,
    private val recentArchivesUseCase: RecentArchivesUseCase,
    private val scheduler: BackgroundArchiveScheduler,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private var activePassword: CharArray? = null
    private var pendingPasswordAction: PendingPasswordAction? = null
    private var loadJob: Job? = null
    private var previewJob: Job? = null
    private var activePreviewToken: String? = null
    private var previewHandedOffToExternal: Boolean = false

    private val _uiState = MutableStateFlow(
        ArchiveDetailUiState(
            archiveUri = savedStateHandle.get<String>("archiveUri").orEmpty(),
            archiveName = savedStateHandle.get<String>("archiveName").orEmpty(),
            format = ArchiveFormat.fromFileName(savedStateHandle.get<String>("archiveName").orEmpty()),
            currentFolder = savedStateHandle.get<String>(KEY_CURRENT_FOLDER).orEmpty(),
            searchQuery = savedStateHandle.get<String>(KEY_SEARCH_QUERY).orEmpty(),
        ),
    )
    val uiState: StateFlow<ArchiveDetailUiState> = _uiState.asStateFlow()

    private val _navigationEvents = Channel<DetailNavigationEvent>(Channel.BUFFERED)
    val navigationEvents = _navigationEvents.receiveAsFlow()

    init {
        if (_uiState.value.archiveUri.isNotBlank()) {
            loadArchive()
        }
    }

    fun loadArchive(password: CharArray? = activePassword) {
        val uri = _uiState.value.archiveUri
        if (uri.isBlank()) {
            wipeIfTransient(password)
            return
        }
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (_uiState.value.format == null) {
                val metadata = recentArchivesUseCase.inspectAndTrack(uri).getOrNull()
                if (metadata != null) {
                    _uiState.update { state ->
                        state.copy(
                            format = metadata.format,
                            archiveName = state.archiveName.ifBlank { metadata.displayName },
                        )
                    }
                }
            }
            _uiState.update { state ->
                state.copy(
                    isLoading = state.allEntries.isEmpty(),
                    error = null,
                    passwordError = false,
                    isVerifyingPassword = false,
                )
            }
            try {
                when (val result = listArchiveContentsUseCase(uri, password)) {
                    is ArchiveResult.Success -> {
                        if (pendingPasswordAction is PendingPasswordAction.LoadArchive) {
                            pendingPasswordAction = null
                        }
                        applyLoadedEntries(result.data, password)
                    }
                    is ArchiveResult.Error -> {
                        when (result.error) {
                            ArchiveError.PasswordRequired -> {
                                val isHeaderEncryptedSevenZ = _uiState.value.format == ArchiveFormat.SEVEN_Z
                                if (pendingPasswordAction == null) {
                                    pendingPasswordAction = PendingPasswordAction.LoadArchive
                                }
                                _uiState.update { state ->
                                    state.copy(
                                        isLoading = false,
                                        needsPassword = true,
                                        passwordError = password != null && password.isNotEmpty(),
                                        isVerifyingPassword = false,
                                        passwordPromptPurpose = PasswordPromptPurpose.OpenArchive,
                                        isReadOnlyHeaderEncrypted = state.isReadOnlyHeaderEncrypted || isHeaderEncryptedSevenZ,
                                    )
                                }
                            }
                            ArchiveError.InvalidPassword -> {
                                if (pendingPasswordAction == null) {
                                    pendingPasswordAction = PendingPasswordAction.LoadArchive
                                }
                                _uiState.update {
                                    it.copy(
                                        isLoading = false,
                                        needsPassword = true,
                                        passwordError = true,
                                        isVerifyingPassword = false,
                                        passwordPromptPurpose = PasswordPromptPurpose.OpenArchive,
                                    )
                                }
                            }
                            else -> _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    isVerifyingPassword = false,
                                    error = result.error,
                                )
                            }
                        }
                    }
                }
            } finally {
                wipeIfTransient(password)
            }
        }
    }

    fun onSubmitPassword(password: CharArray) {
        when (val action = pendingPasswordAction ?: PendingPasswordAction.LoadArchive) {
            is PendingPasswordAction.PreviewEntry -> {
                startPreview(
                    entryPath = action.entryPath,
                    fileName = action.fileName,
                    candidatePassword = password,
                )
            }
            PendingPasswordAction.LoadArchive,
            is PendingPasswordAction.AddFiles,
            is PendingPasswordAction.Extract,
            is PendingPasswordAction.ExtractSingle,
            is PendingPasswordAction.DeleteEntries -> {
                verifyPasswordAndContinue(password, action)
            }
        }
    }

    private fun verifyPasswordAndContinue(password: CharArray, action: PendingPasswordAction) {
        val uri = _uiState.value.archiveUri
        if (uri.isBlank()) {
            wipeIfTransient(password)
            return
        }
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    passwordError = false,
                    isVerifyingPassword = true,
                    error = null,
                )
            }
            try {
                when (val result = listArchiveContentsUseCase(uri, password)) {
                    is ArchiveResult.Success -> {
                        pendingPasswordAction = null
                        applyLoadedEntries(result.data, password)
                        when (action) {
                            PendingPasswordAction.LoadArchive -> Unit
                            is PendingPasswordAction.PreviewEntry ->
                                startPreview(action.entryPath, action.fileName, activePassword)
                            is PendingPasswordAction.AddFiles ->
                                executeAddFiles(action.fileUris, action.progressTitle)
                            is PendingPasswordAction.Extract ->
                                executeExtract(action.destinationTreeUri, action.selectedOnly, action.progressTitle)
                            is PendingPasswordAction.ExtractSingle ->
                                executeExtractSingle(action.entryPath, action.destinationTreeUri, action.progressTitle)
                            is PendingPasswordAction.DeleteEntries ->
                                executeDeleteSelectedEntries(action.progressTitle)
                        }
                    }
                    is ArchiveResult.Error -> {
                        when (result.error) {
                            ArchiveError.PasswordRequired,
                            ArchiveError.InvalidPassword -> _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    needsPassword = true,
                                    passwordError = true,
                                    isVerifyingPassword = false,
                                )
                            }
                            else -> {
                                pendingPasswordAction = null
                                _uiState.update {
                                    it.copy(
                                        isLoading = false,
                                        needsPassword = false,
                                        isVerifyingPassword = false,
                                        error = result.error,
                                    )
                                }
                            }
                        }
                    }
                }
            } finally {
                wipeIfTransient(password)
            }
        }
    }

    private fun applyLoadedEntries(entries: List<ArchiveEntry>, password: CharArray?) {
        storeActivePassword(password)
        val detectedHeaderEncrypted = entries.any { it.isHeaderEncrypted }
        val validPaths = entries.map { it.path.trimEnd('/') }.toSet()
        _uiState.update { state ->
            val resolvedFolder = resolveExistingFolder(validPaths, state.currentFolder)
            if (resolvedFolder != state.currentFolder) {
                savedStateHandle[KEY_CURRENT_FOLDER] = resolvedFolder
            }
            val prunedSelected = state.selectedPaths.filterTo(LinkedHashSet()) { sel ->
                sel in validPaths || validPaths.any { it.startsWith("$sel/") }
            }
            state.copy(
                isLoading = false,
                needsPassword = false,
                passwordError = false,
                isVerifyingPassword = false,
                passwordPromptPurpose = PasswordPromptPurpose.OpenArchive,
                isReadOnlyHeaderEncrypted = state.isReadOnlyHeaderEncrypted || detectedHeaderEncrypted,
                currentFolder = resolvedFolder,
                selectedPaths = prunedSelected,
                isSelectionMode = state.isSelectionMode && (prunedSelected.isNotEmpty() || entries.isNotEmpty()),
                allEntries = entries,
                visibleNodes = buildVisibleNodes(entries, resolvedFolder, state.searchQuery),
            )
        }
    }

    private fun resolveExistingFolder(validPaths: Set<String>, currentFolder: String): String {
        var candidate = currentFolder.trim('/')
        while (candidate.isNotEmpty()) {
            val prefix = "$candidate/"
            if (candidate in validPaths || validPaths.any { it.startsWith(prefix) }) {
                return candidate
            }
            candidate = if (candidate.contains('/')) candidate.substringBeforeLast('/') else ""
        }
        return ""
    }

    fun onEnterFolder(folderPath: String) {
        savedStateHandle[KEY_CURRENT_FOLDER] = folderPath
        _uiState.update { state ->
            state.copy(
                currentFolder = folderPath,
                isSelectionMode = false,
                selectedPaths = emptySet(),
                isBulkDeleteDialogVisible = false,
                visibleNodes = buildVisibleNodes(state.allEntries, folderPath, state.searchQuery),
            )
        }
    }

    fun onNavigateUpFolder(): Boolean {
        val current = _uiState.value.currentFolder
        if (current.isEmpty()) return false
        val parent = if (current.contains('/')) current.substringBeforeLast('/') else ""
        onEnterFolder(parent)
        return true
    }

    fun onSearchQueryChanged(query: String) {
        savedStateHandle[KEY_SEARCH_QUERY] = query
        _uiState.update { state ->
            state.copy(
                searchQuery = query,
                visibleNodes = buildVisibleNodes(state.allEntries, state.currentFolder, query),
            )
        }
    }

    fun enterSelectionMode(initialPath: String? = null) {
        _uiState.update { state ->
            if (state.visibleNodes.isEmpty() && state.selectedPaths.isEmpty()) return@update state
            val updated = if (initialPath != null) {
                state.selectedPaths + initialPath
            } else {
                state.selectedPaths
            }
            state.copy(
                isSelectionMode = true,
                selectedPaths = updated,
                isBulkDeleteDialogVisible = false,
            )
        }
    }

    fun exitSelectionMode() {
        _uiState.update {
            it.copy(
                isSelectionMode = false,
                selectedPaths = emptySet(),
                isBulkDeleteDialogVisible = false,
            )
        }
    }

    fun onToggleSelection(path: String) {
        _uiState.update { state ->
            val updated = if (path in state.selectedPaths) {
                state.selectedPaths - path
            } else {
                state.selectedPaths + path
            }
            state.copy(selectedPaths = updated)
        }
    }

    fun onSelectAllVisible() {
        _uiState.update { state ->
            val visibleSet = state.visibleNodes.map { it.fullPath }.toSet()
            if (visibleSet.isEmpty()) return@update state
            val allVisibleSelected = visibleSet.all { it in state.selectedPaths }
            val updated = if (allVisibleSelected) {
                state.selectedPaths - visibleSet
            } else {
                state.selectedPaths + visibleSet
            }
            state.copy(
                isSelectionMode = true,
                selectedPaths = updated,
            )
        }
    }

    fun onClearSelection() {
        exitSelectionMode()
    }

    fun onExtract(destinationTreeUri: String, selectedOnly: Boolean, progressTitle: String) {
        val state = _uiState.value
        if (selectedOnly && state.selectedPaths.isEmpty()) return
        val selection = if (selectedOnly) state.selectedPaths else null
        if (requiresPasswordForSelection(selection)) {
            promptForPassword(
                action = PendingPasswordAction.Extract(
                    destinationTreeUri = destinationTreeUri,
                    selectedOnly = selectedOnly,
                    progressTitle = progressTitle,
                ),
                purpose = PasswordPromptPurpose.Extract(
                    selectedCount = if (selectedOnly) state.selectedPaths.size else null,
                ),
            )
            return
        }
        executeExtract(destinationTreeUri, selectedOnly, progressTitle)
    }

    private fun executeExtract(destinationTreeUri: String, selectedOnly: Boolean, progressTitle: String) {
        val state = _uiState.value
        if (selectedOnly && state.selectedPaths.isEmpty()) return
        val selection = if (selectedOnly) state.selectedPaths else null
        val opId = scheduler.enqueueExtractArchive(
            archiveUri = state.archiveUri,
            archiveName = state.archiveName,
            destinationTreeUri = destinationTreeUri,
            selectedPaths = selection,
            password = activePassword,
        )
        viewModelScope.launch {
            _navigationEvents.send(DetailNavigationEvent.OpenProgress(opId, progressTitle))
        }
    }

    fun onAddFilesToArchive(fileUris: List<String>, progressTitle: String) {
        if (fileUris.isEmpty() || !canModifyCurrentArchive()) return
        if (requiresPasswordForArchiveMutation()) {
            promptForPassword(
                action = PendingPasswordAction.AddFiles(
                    fileUris = fileUris,
                    progressTitle = progressTitle,
                ),
                purpose = PasswordPromptPurpose.AddFiles(fileUris.size),
            )
            return
        }
        executeAddFiles(fileUris, progressTitle)
    }

    private fun executeAddFiles(fileUris: List<String>, progressTitle: String) {
        if (!canModifyCurrentArchive()) return
        val state = _uiState.value
        viewModelScope.launch {
            when (val sourcesResult = recentArchivesUseCase.resolveSources(fileUris, isTree = false)) {
                is ArchiveResult.Success -> {
                    val sources = sourcesResult.data
                    if (sources.isEmpty()) return@launch
                    val opId = scheduler.enqueueAddEntries(
                        archiveUri = state.archiveUri,
                        archiveName = state.archiveName,
                        sources = sources,
                        password = activePassword,
                    )
                    observeMutationAndReload(opId)
                    _navigationEvents.send(DetailNavigationEvent.OpenProgress(opId, progressTitle))
                }
                is ArchiveResult.Error -> {
                    _uiState.update { it.copy(error = sourcesResult.error) }
                }
            }
        }
    }

    fun onRequestBulkDelete() {
        _uiState.update { state ->
            if (state.selectedPaths.isEmpty() ||
                state.format?.canModifyEntries != true ||
                state.isReadOnlyHeaderEncrypted
            ) {
                state
            } else {
                state.copy(isBulkDeleteDialogVisible = true)
            }
        }
    }

    fun onDismissBulkDelete() {
        _uiState.update { it.copy(isBulkDeleteDialogVisible = false) }
    }

    fun onConfirmBulkDeleteSelected(progressTitle: String) {
        _uiState.update { it.copy(isBulkDeleteDialogVisible = false) }
        onDeleteSelectedEntries(progressTitle)
    }

    fun onDeleteSelectedEntries(progressTitle: String) {
        val state = _uiState.value
        if (state.selectedPaths.isEmpty() || !canModifyCurrentArchive()) return
        if (requiresPasswordForArchiveMutation()) {
            promptForPassword(
                action = PendingPasswordAction.DeleteEntries(progressTitle),
                purpose = PasswordPromptPurpose.DeleteEntries(state.selectedPaths.size),
            )
            return
        }
        executeDeleteSelectedEntries(progressTitle)
    }

    private fun executeDeleteSelectedEntries(progressTitle: String) {
        if (!canModifyCurrentArchive()) return
        val state = _uiState.value
        if (state.selectedPaths.isEmpty()) return
        val opId = scheduler.enqueueDeleteEntries(
            archiveUri = state.archiveUri,
            archiveName = state.archiveName,
            entryPaths = state.selectedPaths,
            password = activePassword,
        )
        observeMutationAndReload(opId)
        _uiState.update {
            it.copy(
                isSelectionMode = false,
                selectedPaths = emptySet(),
                isBulkDeleteDialogVisible = false,
            )
        }
        viewModelScope.launch {
            _navigationEvents.send(DetailNavigationEvent.OpenProgress(opId, progressTitle))
        }
    }

    private fun observeMutationAndReload(operationId: String) {
        if (operationId.isBlank()) return
        viewModelScope.launch {
            val terminal = scheduler.observeOperation(operationId).first { progress ->
                progress is OperationProgress.Succeeded ||
                    progress is OperationProgress.Failed ||
                    progress is OperationProgress.Cancelled
            }
            if (terminal is OperationProgress.Succeeded) {
                loadArchive(activePassword)
            }
        }
    }

    fun onPreviewEntry(node: DisplayArchiveNode) {
        if (node.isDirectory) {
            onEnterFolder(node.fullPath)
            return
        }
        val fileName = node.name.substringAfterLast('/')
        if (node.isEncrypted && activePassword == null) {
            promptForPassword(
                action = PendingPasswordAction.PreviewEntry(
                    entryPath = node.fullPath,
                    fileName = fileName,
                ),
                purpose = PasswordPromptPurpose.PreviewEntry(fileName),
                hidePreview = true,
            )
            return
        }
        startPreview(entryPath = node.fullPath, fileName = fileName)
    }

    fun onRetryPreview() {
        val failed = _uiState.value.previewState as? PreviewUiState.Failed ?: return
        startPreview(entryPath = failed.entryPath, fileName = failed.fileName)
    }

    fun onMarkPreviewExternalHandoff() {
        previewHandedOffToExternal = true
    }

    fun onClosePreview() {
        previewJob?.cancel()
        previewJob = null
        releaseActivePreviewIfUnused()
        _uiState.update { it.copy(previewState = PreviewUiState.Hidden) }
    }

    fun onExtractSingleEntry(
        entryPath: String,
        destinationTreeUri: String,
        progressTitle: String,
    ) {
        if (requiresPasswordForSelection(setOf(entryPath))) {
            onClosePreview()
            promptForPassword(
                action = PendingPasswordAction.ExtractSingle(
                    entryPath = entryPath,
                    destinationTreeUri = destinationTreeUri,
                    progressTitle = progressTitle,
                ),
                purpose = PasswordPromptPurpose.Extract(selectedCount = 1),
            )
            return
        }
        executeExtractSingle(entryPath, destinationTreeUri, progressTitle)
    }

    private fun executeExtractSingle(
        entryPath: String,
        destinationTreeUri: String,
        progressTitle: String,
    ) {
        val state = _uiState.value
        onClosePreview()
        val opId = scheduler.enqueueExtractArchive(
            archiveUri = state.archiveUri,
            archiveName = state.archiveName,
            destinationTreeUri = destinationTreeUri,
            selectedPaths = setOf(entryPath),
            password = activePassword,
        )
        viewModelScope.launch {
            _navigationEvents.send(DetailNavigationEvent.OpenProgress(opId, progressTitle))
        }
    }

    private fun promptForPassword(
        action: PendingPasswordAction,
        purpose: PasswordPromptPurpose,
        hidePreview: Boolean = false,
    ) {
        pendingPasswordAction = action
        _uiState.update { state ->
            state.copy(
                previewState = if (hidePreview) PreviewUiState.Hidden else state.previewState,
                needsPassword = true,
                passwordError = false,
                isVerifyingPassword = false,
                passwordPromptPurpose = purpose,
            )
        }
    }

    private fun startPreview(
        entryPath: String,
        fileName: String,
        candidatePassword: CharArray? = activePassword,
    ) {
        val state = _uiState.value
        if (state.archiveUri.isBlank()) {
            wipeIfTransient(candidatePassword)
            return
        }
        previewJob?.cancel()
        releaseActivePreviewIfUnused()
        previewHandedOffToExternal = false

        if (!state.needsPassword) {
            _uiState.update {
                it.copy(previewState = PreviewUiState.Loading(entryPath = entryPath, fileName = fileName))
            }
        } else {
            _uiState.update {
                it.copy(
                    passwordError = false,
                    isVerifyingPassword = true,
                )
            }
        }

        previewJob = viewModelScope.launch {
            try {
                when (
                    val result = previewArchiveEntryUseCase(
                        archiveUri = state.archiveUri,
                        archiveName = state.archiveName,
                        entryPath = entryPath,
                        isDirectory = false,
                        password = candidatePassword,
                    )
                ) {
                    is ArchiveResult.Success -> {
                        if (!currentCoroutineContext().isActive) {
                            releaseTokenAsync(result.data.cacheToken)
                            return@launch
                        }
                        storeActivePassword(candidatePassword)
                        pendingPasswordAction = null
                        activePreviewToken = result.data.cacheToken
                        _uiState.update {
                            it.copy(
                                needsPassword = false,
                                passwordError = false,
                                isVerifyingPassword = false,
                                passwordPromptPurpose = PasswordPromptPurpose.OpenArchive,
                                previewState = PreviewUiState.Ready(result.data),
                            )
                        }
                    }
                    is ArchiveResult.Error -> {
                        when (result.error) {
                            ArchiveError.PasswordRequired -> {
                                pendingPasswordAction = PendingPasswordAction.PreviewEntry(entryPath, fileName)
                                _uiState.update {
                                    it.copy(
                                        previewState = PreviewUiState.Hidden,
                                        needsPassword = true,
                                        passwordError = candidatePassword != null && candidatePassword.isNotEmpty(),
                                        isVerifyingPassword = false,
                                        passwordPromptPurpose = PasswordPromptPurpose.PreviewEntry(fileName),
                                    )
                                }
                            }
                            ArchiveError.InvalidPassword -> {
                                pendingPasswordAction = PendingPasswordAction.PreviewEntry(entryPath, fileName)
                                _uiState.update {
                                    it.copy(
                                        previewState = PreviewUiState.Hidden,
                                        needsPassword = true,
                                        passwordError = true,
                                        isVerifyingPassword = false,
                                        passwordPromptPurpose = PasswordPromptPurpose.PreviewEntry(fileName),
                                    )
                                }
                            }
                            else -> {
                                pendingPasswordAction = null
                                _uiState.update {
                                    it.copy(
                                        needsPassword = false,
                                        passwordError = false,
                                        isVerifyingPassword = false,
                                        passwordPromptPurpose = PasswordPromptPurpose.OpenArchive,
                                        previewState = PreviewUiState.Failed(
                                            entryPath = entryPath,
                                            fileName = fileName,
                                            error = result.error,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } finally {
                wipeIfTransient(candidatePassword)
            }
        }
    }

    private fun canModifyCurrentArchive(): Boolean {
        val state = _uiState.value
        return state.format?.canModifyEntries == true && !state.isReadOnlyHeaderEncrypted
    }

    private fun requiresPasswordForArchiveMutation(): Boolean =
        activePassword == null && _uiState.value.allEntries.any { it.isEncrypted }

    private fun requiresPasswordForSelection(selectedPaths: Set<String>?): Boolean {
        if (activePassword != null) return false
        val state = _uiState.value
        if (state.format == ArchiveFormat.ZIP && selectedPaths != null) {
            return state.allEntries.any { entry ->
                !entry.isDirectory &&
                    entry.isEncrypted &&
                    selectedPaths.any { sel ->
                        val cleanEntry = entry.path.trimEnd('/')
                        cleanEntry == sel || cleanEntry.startsWith("$sel/")
                    }
            }
        }
        return state.allEntries.any { it.isEncrypted }
    }

    private fun storeActivePassword(password: CharArray?) {
        if (password != null && password.isNotEmpty() && password !== activePassword) {
            activePassword?.fill('\u0000')
            activePassword = password.copyOf()
        }
    }

    private fun wipeIfTransient(password: CharArray?) {
        if (password != null && password !== activePassword) {
            password.fill('\u0000')
        }
    }

    private fun releaseActivePreviewIfUnused() {
        val token = activePreviewToken ?: return
        activePreviewToken = null
        if (!previewHandedOffToExternal) {
            releaseTokenAsync(token)
        }
        previewHandedOffToExternal = false
    }

    private fun releaseTokenAsync(token: String) {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            previewArchiveEntryUseCase.release(token)
        }
    }

    fun dismissPasswordPrompt() {
        pendingPasswordAction = null
        _uiState.update {
            it.copy(
                needsPassword = false,
                passwordError = false,
                isVerifyingPassword = false,
                passwordPromptPurpose = PasswordPromptPurpose.OpenArchive,
            )
        }
    }

    override fun onCleared() {
        loadJob?.cancel()
        previewJob?.cancel()
        releaseActivePreviewIfUnused()
        activePassword?.fill('\u0000')
        activePassword = null
        pendingPasswordAction = null
        super.onCleared()
    }

    private fun buildVisibleNodes(
        entries: List<ArchiveEntry>,
        currentFolder: String,
        query: String,
    ): List<DisplayArchiveNode> {
        val trimmedQuery = query.trim().lowercase()
        if (trimmedQuery.isNotEmpty()) {
            val deduplicated = LinkedHashMap<String, DisplayArchiveNode>()
            for (entry in entries) {
                val normalizedPath = entry.path.trimEnd('/')
                if (normalizedPath.isEmpty()) continue
                if (normalizedPath.lowercase().contains(trimmedQuery)) {
                    deduplicated[normalizedPath] = DisplayArchiveNode(
                        fullPath = normalizedPath,
                        name = normalizedPath,
                        isDirectory = entry.isDirectory,
                        uncompressedSize = entry.uncompressedSize,
                        compressedSize = entry.compressedSize,
                        lastModifiedMillis = entry.lastModifiedMillis,
                        isEncrypted = entry.isEncrypted,
                    )
                }
            }
            return deduplicated.values.sortedWith(
                compareBy<DisplayArchiveNode> { !it.isDirectory }
                    .thenBy { it.name.substringAfterLast('/').lowercase() },
            )
        }

        val prefix = if (currentFolder.isEmpty()) "" else "$currentFolder/"
        val nodes = LinkedHashMap<String, DisplayArchiveNode>()

        for (entry in entries) {
            val path = entry.path.trimEnd('/')
            if (prefix.isNotEmpty() && !path.startsWith(prefix)) continue
            val remainder = if (prefix.isEmpty()) path else path.removePrefix(prefix)
            if (remainder.isEmpty()) continue

            val slashIdx = remainder.indexOf('/')
            if (slashIdx >= 0) {
                val childFolderName = remainder.substring(0, slashIdx)
                val childFolderPath = if (prefix.isEmpty()) childFolderName else "$prefix$childFolderName"
                if (childFolderPath !in nodes) {
                    nodes[childFolderPath] = DisplayArchiveNode(
                        fullPath = childFolderPath,
                        name = childFolderName,
                        isDirectory = true,
                        uncompressedSize = 0L,
                        compressedSize = 0L,
                        lastModifiedMillis = entry.lastModifiedMillis,
                        isEncrypted = entry.isEncrypted,
                    )
                }
            } else {
                nodes[path] = DisplayArchiveNode(
                    fullPath = path,
                    name = remainder,
                    isDirectory = entry.isDirectory,
                    uncompressedSize = entry.uncompressedSize,
                    compressedSize = entry.compressedSize,
                    lastModifiedMillis = entry.lastModifiedMillis,
                    isEncrypted = entry.isEncrypted,
                )
            }
        }

        return nodes.values.sortedWith(
            compareBy<DisplayArchiveNode> { !it.isDirectory }.thenBy { it.name.lowercase() },
        )
    }

    private companion object {
        const val KEY_CURRENT_FOLDER = "current_folder"
        const val KEY_SEARCH_QUERY = "search_query"
    }
}
