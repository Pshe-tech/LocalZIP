package com.aistudio.sevenzipmobile.ui.home

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aistudio.sevenzipmobile.domain.model.ArchiveError
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.model.ArchiveMetadata
import com.aistudio.sevenzipmobile.domain.model.ArchiveResult
import com.aistudio.sevenzipmobile.domain.model.SafSourceItem
import com.aistudio.sevenzipmobile.domain.repository.BackgroundArchiveScheduler
import com.aistudio.sevenzipmobile.domain.usecase.RecentArchivesUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HomeUiState(
    val isLoading: Boolean = false,
    val allRecentArchives: List<ArchiveMetadata> = emptyList(),
    val recentArchives: List<ArchiveMetadata> = emptyList(),
    val searchQuery: String = "",
    val selectedFormatFilter: ArchiveFormat? = null,
    val isSelectionMode: Boolean = false,
    val selectedArchiveUris: Set<String> = emptySet(),
    val isBulkDeleteDialogVisible: Boolean = false,
    val activeError: ArchiveError? = null,
    val isCreateSheetVisible: Boolean = false,
    val createSources: List<SafSourceItem> = emptyList(),
    val selectedCreateFormat: ArchiveFormat = ArchiveFormat.ZIP,
    val createArchiveName: String = "archive.zip",
    val pendingExtractArchive: ArchiveMetadata? = null,
    val needsExtractPassword: Boolean = false,
    val extractPasswordError: Boolean = false,
    val isVerifyingExtractPassword: Boolean = false,
) {
    val hasActiveFilters: Boolean
        get() = searchQuery.isNotBlank() || selectedFormatFilter != null
}

sealed interface HomeNavigationEvent {
    data class OpenArchiveDetail(val uriString: String, val displayName: String) : HomeNavigationEvent
    data class OpenProgress(val operationId: String, val operationTitle: String) : HomeNavigationEvent
}

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val recentArchivesUseCase: RecentArchivesUseCase,
    private val scheduler: BackgroundArchiveScheduler,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private var pendingCreatePassword: CharArray? = null
    private var pendingExtractTreeUri: String? = savedStateHandle[KEY_PENDING_EXTRACT_DEST_URI]
    private var pendingExtractTitle: String = savedStateHandle[KEY_PENDING_EXTRACT_TITLE] ?: ""
    private var extractCheckJob: Job? = null

    private val _uiState = MutableStateFlow(
        HomeUiState(
            searchQuery = savedStateHandle.get<String>(KEY_SEARCH_QUERY).orEmpty(),
            selectedFormatFilter = savedStateHandle.get<String>(KEY_FORMAT_FILTER)
                ?.let { runCatching { ArchiveFormat.valueOf(it) }.getOrNull() },
            isCreateSheetVisible = savedStateHandle[KEY_CREATE_SHEET_OPEN] ?: false,
            createArchiveName = savedStateHandle[KEY_CREATE_NAME] ?: "archive.zip",
            selectedCreateFormat = savedStateHandle.get<String>(KEY_CREATE_FORMAT)
                ?.let { runCatching { ArchiveFormat.valueOf(it) }.getOrNull() }
                ?: ArchiveFormat.ZIP,
            pendingExtractArchive = restorePendingExtractArchive(savedStateHandle),
            needsExtractPassword = !pendingExtractTreeUri.isNullOrBlank() &&
                restorePendingExtractArchive(savedStateHandle) != null,
        ),
    )
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val _navigationEvents = Channel<HomeNavigationEvent>(Channel.BUFFERED)
    val navigationEvents = _navigationEvents.receiveAsFlow()

    init {
        viewModelScope.launch {
            recentArchivesUseCase.observeRecent().collect { recent ->
                val validUris = recent.map { it.uriString }.toSet()
                _uiState.update { state ->
                    val prunedSelection = state.selectedArchiveUris.intersect(validUris)
                    state.copy(
                        allRecentArchives = recent,
                        recentArchives = filterArchivesList(
                            archives = recent,
                            query = state.searchQuery,
                            formatFilter = state.selectedFormatFilter,
                        ),
                        selectedArchiveUris = prunedSelection,
                        isSelectionMode = state.isSelectionMode && recent.isNotEmpty(),
                    )
                }
            }
        }
    }

    fun onSearchQueryChanged(query: String) {
        savedStateHandle[KEY_SEARCH_QUERY] = query
        _uiState.update { state ->
            state.copy(
                searchQuery = query,
                recentArchives = filterArchivesList(
                    archives = state.allRecentArchives,
                    query = query,
                    formatFilter = state.selectedFormatFilter,
                ),
            )
        }
    }

    fun onFormatFilterSelected(format: ArchiveFormat?) {
        val nextFormat = if (format != null && format == _uiState.value.selectedFormatFilter) {
            null
        } else {
            format
        }
        savedStateHandle[KEY_FORMAT_FILTER] = nextFormat?.name
        _uiState.update { state ->
            state.copy(
                selectedFormatFilter = nextFormat,
                recentArchives = filterArchivesList(
                    archives = state.allRecentArchives,
                    query = state.searchQuery,
                    formatFilter = nextFormat,
                ),
            )
        }
    }

    fun onClearSearchFilters() {
        savedStateHandle[KEY_SEARCH_QUERY] = ""
        savedStateHandle[KEY_FORMAT_FILTER] = null
        _uiState.update { state ->
            state.copy(
                searchQuery = "",
                selectedFormatFilter = null,
                recentArchives = state.allRecentArchives,
            )
        }
    }

    fun onArchiveFilePicked(uriString: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, activeError = null) }
            when (val result = recentArchivesUseCase.inspectAndTrack(uriString)) {
                is ArchiveResult.Success -> {
                    _uiState.update { it.copy(isLoading = false) }
                    _navigationEvents.send(
                        HomeNavigationEvent.OpenArchiveDetail(
                            result.data.uriString,
                            result.data.displayName,
                        ),
                    )
                }
                is ArchiveResult.Error -> {
                    _uiState.update { it.copy(isLoading = false, activeError = result.error) }
                }
            }
        }
    }

    fun onOpenArchiveDetails(metadata: ArchiveMetadata) {
        viewModelScope.launch {
            _uiState.update { it.copy(activeError = null) }
            when (val result = recentArchivesUseCase.inspectAndTrack(metadata.uriString)) {
                is ArchiveResult.Success -> {
                    _navigationEvents.send(
                        HomeNavigationEvent.OpenArchiveDetail(
                            result.data.uriString,
                            result.data.displayName,
                        ),
                    )
                }
                is ArchiveResult.Error -> {
                    _uiState.update { it.copy(activeError = result.error) }
                }
            }
        }
    }

    fun onPrepareExtract(metadata: ArchiveMetadata) {
        extractCheckJob?.cancel()
        savedStateHandle[KEY_PENDING_EXTRACT_URI] = metadata.uriString
        savedStateHandle[KEY_PENDING_EXTRACT_NAME] = metadata.displayName
        savedStateHandle[KEY_PENDING_EXTRACT_FORMAT] = metadata.format.name
        savedStateHandle[KEY_PENDING_EXTRACT_DEST_URI] = null
        savedStateHandle[KEY_PENDING_EXTRACT_TITLE] = null
        pendingExtractTreeUri = null
        pendingExtractTitle = ""
        _uiState.update {
            it.copy(
                pendingExtractArchive = metadata,
                needsExtractPassword = false,
                extractPasswordError = false,
                isVerifyingExtractPassword = false,
            )
        }
    }

    fun onExtractDestinationPicked(treeUriString: String, title: String) {
        val archive = _uiState.value.pendingExtractArchive ?: return
        extractCheckJob?.cancel()
        if (!archive.format.supportsEncryption) {
            enqueueExtractAndClear(archive, treeUriString, password = null, title = title)
            return
        }
        extractCheckJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, activeError = null) }
            when (val result = recentArchivesUseCase.listContents(archive.uriString, password = null)) {
                is ArchiveResult.Success -> {
                    _uiState.update { it.copy(isLoading = false) }
                    if (result.data.any { entry -> entry.isEncrypted && !entry.isDirectory }) {
                        promptExtractPassword(treeUriString, title)
                    } else {
                        enqueueExtractAndClear(archive, treeUriString, password = null, title = title)
                    }
                }
                is ArchiveResult.Error -> {
                    _uiState.update { it.copy(isLoading = false) }
                    when (result.error) {
                        ArchiveError.PasswordRequired,
                        ArchiveError.InvalidPassword -> promptExtractPassword(treeUriString, title)
                        else -> {
                            onClearPendingExtract()
                            _uiState.update { it.copy(activeError = result.error) }
                        }
                    }
                }
            }
        }
    }

    fun onSubmitExtractPassword(password: CharArray) {
        val archive = _uiState.value.pendingExtractArchive
        val destTreeUri = pendingExtractTreeUri
        val title = pendingExtractTitle
        if (archive == null || destTreeUri.isNullOrBlank()) {
            password.fill('\u0000')
            onClearPendingExtract()
            return
        }
        extractCheckJob?.cancel()
        extractCheckJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isVerifyingExtractPassword = true,
                    extractPasswordError = false,
                )
            }
            try {
                when (val result = recentArchivesUseCase.listContents(archive.uriString, password)) {
                    is ArchiveResult.Success -> {
                        enqueueExtractAndClear(
                            archive = archive,
                            treeUriString = destTreeUri,
                            password = password,
                            title = title,
                        )
                    }
                    is ArchiveResult.Error -> {
                        when (result.error) {
                            ArchiveError.PasswordRequired,
                            ArchiveError.InvalidPassword -> {
                                _uiState.update {
                                    it.copy(
                                        needsExtractPassword = true,
                                        extractPasswordError = true,
                                        isVerifyingExtractPassword = false,
                                    )
                                }
                            }
                            else -> {
                                onClearPendingExtract()
                                _uiState.update { it.copy(activeError = result.error) }
                            }
                        }
                    }
                }
            } finally {
                password.fill('\u0000')
            }
        }
    }

    fun onDismissExtractPassword() {
        extractCheckJob?.cancel()
        onClearPendingExtract()
    }

    fun onClearPendingExtract() {
        savedStateHandle[KEY_PENDING_EXTRACT_URI] = null
        savedStateHandle[KEY_PENDING_EXTRACT_NAME] = null
        savedStateHandle[KEY_PENDING_EXTRACT_FORMAT] = null
        savedStateHandle[KEY_PENDING_EXTRACT_DEST_URI] = null
        savedStateHandle[KEY_PENDING_EXTRACT_TITLE] = null
        pendingExtractTreeUri = null
        pendingExtractTitle = ""
        _uiState.update {
            it.copy(
                pendingExtractArchive = null,
                needsExtractPassword = false,
                extractPasswordError = false,
                isVerifyingExtractPassword = false,
            )
        }
    }

    private fun promptExtractPassword(treeUriString: String, title: String) {
        pendingExtractTreeUri = treeUriString
        pendingExtractTitle = title
        savedStateHandle[KEY_PENDING_EXTRACT_DEST_URI] = treeUriString
        savedStateHandle[KEY_PENDING_EXTRACT_TITLE] = title
        _uiState.update {
            it.copy(
                needsExtractPassword = true,
                extractPasswordError = false,
                isVerifyingExtractPassword = false,
            )
        }
    }

    private fun enqueueExtractAndClear(
        archive: ArchiveMetadata,
        treeUriString: String,
        password: CharArray?,
        title: String,
    ) {
        onClearPendingExtract()
        val opId = scheduler.enqueueExtractArchive(
            archiveUri = archive.uriString,
            archiveName = archive.displayName,
            destinationTreeUri = treeUriString,
            selectedPaths = null,
            password = password,
        )
        viewModelScope.launch {
            _navigationEvents.send(HomeNavigationEvent.OpenProgress(opId, title))
        }
    }

    fun onRemoveRecent(uriString: String) {
        viewModelScope.launch {
            recentArchivesUseCase.removeRecent(uriString)
        }
    }

    fun enterSelectionMode(initialUri: String? = null) {
        _uiState.update { state ->
            if (state.allRecentArchives.isEmpty()) return@update state
            val nextSelection = if (initialUri != null) {
                state.selectedArchiveUris + initialUri
            } else {
                state.selectedArchiveUris
            }
            state.copy(
                isSelectionMode = true,
                selectedArchiveUris = nextSelection,
                isBulkDeleteDialogVisible = false,
            )
        }
    }

    fun exitSelectionMode() {
        _uiState.update {
            it.copy(
                isSelectionMode = false,
                selectedArchiveUris = emptySet(),
                isBulkDeleteDialogVisible = false,
            )
        }
    }

    fun onToggleArchiveSelection(uriString: String) {
        _uiState.update { state ->
            val updated = if (uriString in state.selectedArchiveUris) {
                state.selectedArchiveUris - uriString
            } else {
                state.selectedArchiveUris + uriString
            }
            state.copy(selectedArchiveUris = updated)
        }
    }

    fun onSelectAllVisibleArchives() {
        _uiState.update { state ->
            val visibleUris = state.recentArchives.map { it.uriString }.toSet()
            if (visibleUris.isEmpty()) return@update state
            val allVisibleSelected = visibleUris.all { it in state.selectedArchiveUris }
            val updated = if (allVisibleSelected) {
                state.selectedArchiveUris - visibleUris
            } else {
                state.selectedArchiveUris + visibleUris
            }
            state.copy(
                isSelectionMode = true,
                selectedArchiveUris = updated,
            )
        }
    }

    fun onRequestBulkDelete() {
        _uiState.update { state ->
            if (state.selectedArchiveUris.isEmpty()) state
            else state.copy(isBulkDeleteDialogVisible = true)
        }
    }

    fun onDismissBulkDelete() {
        _uiState.update { it.copy(isBulkDeleteDialogVisible = false) }
    }

    fun onConfirmBulkDelete(deleteBackingFiles: Boolean) {
        val urisToDelete = _uiState.value.selectedArchiveUris
        if (urisToDelete.isEmpty()) {
            exitSelectionMode()
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    isBulkDeleteDialogVisible = false,
                    activeError = null,
                )
            }
            when (val result = recentArchivesUseCase.bulkDelete(urisToDelete, deleteBackingFiles)) {
                is ArchiveResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isSelectionMode = false,
                            selectedArchiveUris = emptySet(),
                        )
                    }
                }
                is ArchiveResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isSelectionMode = false,
                            selectedArchiveUris = emptySet(),
                            activeError = result.error,
                        )
                    }
                }
            }
        }
    }

    fun onOpenCreateSheet() {
        savedStateHandle[KEY_CREATE_SHEET_OPEN] = true
        _uiState.update { it.copy(isCreateSheetVisible = true, activeError = null) }
    }

    fun onDismissCreateSheet() {
        clearPendingCreatePassword()
        savedStateHandle[KEY_CREATE_SHEET_OPEN] = false
        _uiState.update { it.copy(isCreateSheetVisible = false) }
    }

    fun onCreateFormatChanged(format: ArchiveFormat) {
        if (!format.canWrite) return
        val state = _uiState.value
        val previousExt = ".${state.selectedCreateFormat.primaryExtension}"
        val strippedCurrent = if (state.createArchiveName.endsWith(previousExt, ignoreCase = true)) {
            state.createArchiveName.dropLast(previousExt.length)
        } else {
            state.createArchiveName.substringBeforeLast('.', state.createArchiveName)
        }
        val singleFileSource = state.createSources.singleOrNull()?.takeIf { !it.isDirectory }
        val baseName = when {
            !format.isMultiFileContainer && singleFileSource != null ->
                singleFileSource.displayName.ifBlank { strippedCurrent.ifBlank { "archive" } }
            format.isMultiFileContainer &&
                !state.selectedCreateFormat.isMultiFileContainer &&
                singleFileSource != null &&
                strippedCurrent.equals(singleFileSource.displayName, ignoreCase = true) ->
                singleFileSource.displayName.substringBeforeLast('.').ifBlank { "archive" }
            else -> strippedCurrent.ifBlank { "archive" }
        }
        val updatedName = "$baseName.${format.primaryExtension}"
        savedStateHandle[KEY_CREATE_FORMAT] = format.name
        savedStateHandle[KEY_CREATE_NAME] = updatedName
        _uiState.update {
            it.copy(
                selectedCreateFormat = format,
                createArchiveName = updatedName,
            )
        }
    }

    fun onCreateArchiveNameChanged(name: String) {
        savedStateHandle[KEY_CREATE_NAME] = name
        _uiState.update { it.copy(createArchiveName = name) }
    }

    fun onCreateSourcesPicked(uris: List<String>, isTree: Boolean) {
        viewModelScope.launch {
            when (val result = recentArchivesUseCase.resolveSources(uris, isTree)) {
                is ArchiveResult.Success -> {
                    _uiState.update { state ->
                        val merged = if (!state.selectedCreateFormat.isMultiFileContainer && !isTree && result.data.size == 1) {
                            result.data
                        } else {
                            (state.createSources + result.data).distinctBy { it.uriString }
                        }
                        val formatExt = ".${state.selectedCreateFormat.primaryExtension}"
                        val existingBase = if (state.createArchiveName.endsWith(formatExt, ignoreCase = true)) {
                            state.createArchiveName.dropLast(formatExt.length)
                        } else {
                            state.createArchiveName.substringBeforeLast('.')
                        }.ifBlank { "archive" }
                        val suggestedBase = when {
                            !state.selectedCreateFormat.isMultiFileContainer && merged.size == 1 ->
                                merged.first().displayName.ifBlank { "archive" }
                            state.createSources.isEmpty() && merged.size == 1 ->
                                merged.first().displayName.substringBeforeLast('.').ifBlank { "archive" }
                            else -> existingBase
                        }
                        val newName = "$suggestedBase.${state.selectedCreateFormat.primaryExtension}"
                        savedStateHandle[KEY_CREATE_NAME] = newName
                        state.copy(createSources = merged, createArchiveName = newName, activeError = null)
                    }
                }
                is ArchiveResult.Error -> {
                    _uiState.update { it.copy(activeError = result.error) }
                }
            }
        }
    }

    fun onRemoveCreateSource(uriString: String) {
        _uiState.update { state ->
            state.copy(createSources = state.createSources.filterNot { it.uriString == uriString })
        }
    }

    fun onPrepareCreateArchive(password: CharArray?) {
        clearPendingCreatePassword()
        if (password != null && password.isNotEmpty()) {
            pendingCreatePassword = password.copyOf()
            password.fill('\u0000')
        }
    }

    fun onCancelPendingCreateArchive() {
        clearPendingCreatePassword()
    }

    fun onCreateDestinationPicked(
        destinationUri: String,
        password: CharArray? = null,
        progressTitle: String,
    ) {
        val effectivePassword = password ?: pendingCreatePassword
        try {
            val state = _uiState.value
            if (state.createSources.isEmpty()) return
            val opId = scheduler.enqueueCreateArchive(
                sources = state.createSources,
                destinationUri = destinationUri,
                destinationName = state.createArchiveName,
                format = state.selectedCreateFormat,
                password = effectivePassword,
            )
            savedStateHandle[KEY_CREATE_SHEET_OPEN] = false
            _uiState.update {
                it.copy(
                    isCreateSheetVisible = false,
                    createSources = emptyList(),
                )
            }
            viewModelScope.launch {
                _navigationEvents.send(HomeNavigationEvent.OpenProgress(opId, progressTitle))
            }
        } finally {
            password?.fill('\u0000')
            clearPendingCreatePassword()
        }
    }

    fun dismissErrorDialog() {
        _uiState.update { it.copy(activeError = null) }
    }

    override fun onCleared() {
        extractCheckJob?.cancel()
        clearPendingCreatePassword()
        super.onCleared()
    }

    private fun clearPendingCreatePassword() {
        pendingCreatePassword?.fill('\u0000')
        pendingCreatePassword = null
    }

    private companion object {
        const val KEY_SEARCH_QUERY = "home_search_query"
        const val KEY_FORMAT_FILTER = "home_format_filter"
        const val KEY_CREATE_SHEET_OPEN = "create_sheet_open"
        const val KEY_CREATE_FORMAT = "create_format"
        const val KEY_CREATE_NAME = "create_name"
        const val KEY_PENDING_EXTRACT_URI = "pending_extract_uri"
        const val KEY_PENDING_EXTRACT_NAME = "pending_extract_name"
        const val KEY_PENDING_EXTRACT_FORMAT = "pending_extract_format"
        const val KEY_PENDING_EXTRACT_DEST_URI = "pending_extract_dest_uri"
        const val KEY_PENDING_EXTRACT_TITLE = "pending_extract_title"

        fun restorePendingExtractArchive(savedStateHandle: SavedStateHandle): ArchiveMetadata? {
            val uri = savedStateHandle.get<String>(KEY_PENDING_EXTRACT_URI)?.takeIf { it.isNotBlank() }
                ?: return null
            val name = savedStateHandle.get<String>(KEY_PENDING_EXTRACT_NAME).orEmpty()
            val format = savedStateHandle.get<String>(KEY_PENDING_EXTRACT_FORMAT)
                ?.let { runCatching { ArchiveFormat.valueOf(it) }.getOrNull() }
                ?: ArchiveFormat.fromFileName(name)
                ?: ArchiveFormat.ZIP
            return ArchiveMetadata(
                uriString = uri,
                displayName = name,
                sizeBytes = 0L,
                format = format,
                lastOpenedMillis = 0L,
            )
        }
    }
}

internal fun filterArchivesList(
    archives: List<ArchiveMetadata>,
    query: String,
    formatFilter: ArchiveFormat?,
): List<ArchiveMetadata> {
    val normalizedQuery = query.trim().lowercase()
    return archives.filter { archive ->
        val matchesFormat = formatFilter == null || archive.format == formatFilter
        val matchesQuery = normalizedQuery.isEmpty() ||
            archive.displayName.lowercase().contains(normalizedQuery) ||
            archive.format.displayName.lowercase().contains(normalizedQuery) ||
            archive.format.extensions.any { ext -> ext.lowercase().contains(normalizedQuery) }
        matchesFormat && matchesQuery
    }
}
