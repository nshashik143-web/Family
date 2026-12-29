package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AiStreamState
import com.example.ai.ChatMessage
import com.example.ai.FamilyAiService
import com.example.data.FamilyMember
import com.example.data.FamilyTreeJsonCodec
import com.example.data.FamilyTreeRepository
import com.example.data.ImportParseResult
import com.example.data.computeGenerationMap
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class ViewMode {
    TREE,
    ALBUM,
}

data class TreeStats(
    val memberCount: Int = 0,
    val generationCount: Int = 0,
    val storiesCount: Int = 0,
    val portraitsCount: Int = 0,
)

data class EditorState(
    val existingMember: FamilyMember? = null,
    val initialParentId: String = "",
)

class FamilyTreeViewModel(
    private val repository: FamilyTreeRepository,
    private val currentUserId: String,
    private val aiService: FamilyAiService = FamilyAiService(),
) : ViewModel() {

    val membersState: StateFlow<UiState<List<FamilyMember>>> = repository.observeMembers(currentUserId)
        .map<List<FamilyMember>, UiState<List<FamilyMember>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing family members", rootError)
            emit(UiState.Error(rootError.message ?: "Failed to load family tree."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    private val _viewMode = MutableStateFlow(ViewMode.TREE)
    val viewMode: StateFlow<ViewMode> = _viewMode.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _editorState = MutableStateFlow<EditorState?>(null)
    val editorState: StateFlow<EditorState?> = _editorState.asStateFlow()

    private val _showBackupSheet = MutableStateFlow(false)
    val showBackupSheet: StateFlow<Boolean> = _showBackupSheet.asStateFlow()

    private val _showResetDialog = MutableStateFlow(false)
    val showResetDialog: StateFlow<Boolean> = _showResetDialog.asStateFlow()

    private val _showHistorianSheet = MutableStateFlow(false)
    val showHistorianSheet: StateFlow<Boolean> = _showHistorianSheet.asStateFlow()

    private val _chronicleState = MutableStateFlow<AiStreamState>(AiStreamState.Idle)
    val chronicleState: StateFlow<AiStreamState> = _chronicleState.asStateFlow()

    private val _chatMessages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val chatMessages: StateFlow<List<ChatMessage>> = _chatMessages.asStateFlow()

    private val _chatStreamState = MutableStateFlow<AiStreamState>(AiStreamState.Idle)
    val chatStreamState: StateFlow<AiStreamState> = _chatStreamState.asStateFlow()

    private val _bioDraftState = MutableStateFlow<AiStreamState>(AiStreamState.Idle)
    val bioDraftState: StateFlow<AiStreamState> = _bioDraftState.asStateFlow()

    private val _importPreview = MutableStateFlow<ImportParseResult?>(null)
    val importPreview: StateFlow<ImportParseResult?> = _importPreview.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun setViewMode(mode: ViewMode) {
        _viewMode.value = mode
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun openAddMember(initialParentId: String = "") {
        _bioDraftState.value = AiStreamState.Idle
        _editorState.value = EditorState(existingMember = null, initialParentId = initialParentId)
    }

    fun openEditMember(member: FamilyMember) {
        _bioDraftState.value = AiStreamState.Idle
        _editorState.value = EditorState(existingMember = member, initialParentId = member.parentId)
    }

    fun closeEditor() {
        _bioDraftState.value = AiStreamState.Idle
        _editorState.value = null
    }

    fun setBackupSheetVisible(visible: Boolean) {
        _showBackupSheet.value = visible
    }

    fun setResetDialogVisible(visible: Boolean) {
        _showResetDialog.value = visible
    }

    fun setHistorianSheetVisible(visible: Boolean) {
        _showHistorianSheet.value = visible
    }

    fun clearImportPreview() {
        _importPreview.value = null
    }

    fun clearBioDraftState() {
        _bioDraftState.value = AiStreamState.Idle
    }

    fun clearChatHistory() {
        _chatMessages.value = emptyList()
        _chatStreamState.value = AiStreamState.Idle
    }

    fun draftMemberBio(
        name: String,
        years: String,
        spouse: String,
        parentId: String,
        existingNotes: String,
        onBioTextUpdate: (String) -> Unit,
    ) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) {
            _bioDraftState.value = AiStreamState.Error("Enter a full name first so Gemini can draft a story.")
            return
        }
        val parentName = currentMembers().firstOrNull { it.id == parentId }?.name
        viewModelScope.launch {
            _bioDraftState.value = AiStreamState.Loading
            try {
                val result = aiService.streamMemberBio(
                    name = cleanName,
                    years = years.trim(),
                    spouse = spouse.trim(),
                    parentName = parentName,
                    existingNotes = existingNotes.trim(),
                    onChunk = { partial ->
                        _bioDraftState.value = AiStreamState.Streaming(partial)
                        onBioTextUpdate(partial.take(2000))
                    }
                )
                if (result.isNotBlank()) {
                    _bioDraftState.value = AiStreamState.Success(result)
                    onBioTextUpdate(result.take(2000))
                } else {
                    _bioDraftState.value = AiStreamState.Error("Gemini returned an empty response. Please try again.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Bio draft timed out", e)
                _bioDraftState.value = AiStreamState.Error("Story generation timed out. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Bio draft failed", e)
                _bioDraftState.value = AiStreamState.Error(e.localizedMessage ?: "Failed to draft story.")
            }
        }
    }

    fun generateFamilyChronicle() {
        val members = currentMembers()
        if (members.isEmpty()) {
            _chronicleState.value = AiStreamState.Error("Add at least one family member first.")
            return
        }
        viewModelScope.launch {
            _chronicleState.value = AiStreamState.Loading
            try {
                val result = aiService.streamFamilyChronicle(
                    members = members,
                    onChunk = { partial -> _chronicleState.value = AiStreamState.Streaming(partial) }
                )
                if (result.isNotBlank()) {
                    _chronicleState.value = AiStreamState.Success(result)
                } else {
                    _chronicleState.value = AiStreamState.Error("Gemini returned an empty response.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Chronicle generation timed out", e)
                _chronicleState.value = AiStreamState.Error("Chronicle generation timed out. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Chronicle generation failed", e)
                _chronicleState.value = AiStreamState.Error(e.localizedMessage ?: "Failed to generate chronicle.")
            }
        }
    }

    fun sendHistorianQuestion(question: String) {
        val trimmed = question.trim()
        if (trimmed.isEmpty()) return
        val members = currentMembers()
        val previousHistory = _chatMessages.value
        val userMsg = ChatMessage(id = UUID.randomUUID().toString(), isUser = true, text = trimmed)
        _chatMessages.value = previousHistory + userMsg

        viewModelScope.launch {
            _chatStreamState.value = AiStreamState.Loading
            try {
                val reply = aiService.streamChatReply(
                    members = members,
                    history = previousHistory,
                    userQuestion = trimmed,
                    onChunk = { partial -> _chatStreamState.value = AiStreamState.Streaming(partial) }
                )
                if (reply.isNotBlank()) {
                    _chatMessages.value = _chatMessages.value + ChatMessage(
                        id = UUID.randomUUID().toString(),
                        isUser = false,
                        text = reply
                    )
                    _chatStreamState.value = AiStreamState.Idle
                } else {
                    _chatStreamState.value = AiStreamState.Error("Gemini returned an empty reply.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Historian chat timed out", e)
                _chatStreamState.value = AiStreamState.Error("Request timed out. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Historian chat failed", e)
                _chatStreamState.value = AiStreamState.Error(e.localizedMessage ?: "Failed to get response.")
            }
        }
    }

    fun currentMembers(): List<FamilyMember> =
        (membersState.value as? UiState.Success)?.data.orEmpty()

    fun computeStats(members: List<FamilyMember>): TreeStats {
        if (members.isEmpty()) return TreeStats()
        val generations = computeGenerationMap(members).values.maxOrNull() ?: 1
        return TreeStats(
            memberCount = members.size,
            generationCount = generations,
            storiesCount = members.count { it.notes.isNotBlank() },
            portraitsCount = members.count { it.photoDataUrl.isNotBlank() },
        )
    }

    fun saveMember(
        existing: FamilyMember?,
        name: String,
        years: String,
        spouse: String,
        parentId: String,
        photoDataUrl: String,
        notes: String,
    ) {
        val current = currentMembers()
        viewModelScope.launch {
            _isBusy.value = true
            val result = if (existing == null) {
                val nextOrder = (current.maxOfOrNull { it.sortOrder } ?: -1L) + 1L
                repository.addMember(
                    userId = currentUserId,
                    name = name,
                    years = years,
                    spouse = spouse,
                    parentId = parentId,
                    photoDataUrl = photoDataUrl,
                    notes = notes,
                    sortOrder = nextOrder,
                ).map { Unit }
            } else {
                repository.updateMember(
                    userId = currentUserId,
                    memberId = existing.id,
                    name = name,
                    years = years,
                    spouse = spouse,
                    parentId = parentId,
                    photoDataUrl = photoDataUrl,
                    notes = notes,
                )
            }
            _isBusy.value = false
            result.onSuccess {
                _editorState.value = null
                _messages.tryEmit(if (existing == null) "Added $name to your family tree." else "Saved changes for $name.")
            }.onFailure { err ->
                _messages.tryEmit(err.localizedMessage ?: "Could not save member.")
            }
        }
    }

    fun deleteMember(member: FamilyMember) {
        val current = currentMembers()
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.deleteMember(currentUserId, member.id, current)
            _isBusy.value = false
            result.onSuccess {
                _editorState.value = null
                _messages.tryEmit("Removed ${member.name} from the tree.")
            }.onFailure { err ->
                _messages.tryEmit(err.localizedMessage ?: "Could not remove member.")
            }
        }
    }

    fun resetToSample() {
        val current = currentMembers()
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.resetToSample(currentUserId, current)
            _isBusy.value = false
            _showResetDialog.value = false
            result.onSuccess {
                _messages.tryEmit("Sample Rao family loaded.")
            }.onFailure { err ->
                _messages.tryEmit(err.localizedMessage ?: "Could not load sample family.")
            }
        }
    }

    fun buildExportJson(): String {
        return FamilyTreeJsonCodec.exportToJson(currentMembers())
    }

    fun notifyExportSuccess(memberCount: Int) {
        _messages.tryEmit("Exported $memberCount family member(s) to JSON.")
    }

    fun notifyMessage(message: String) {
        _messages.tryEmit(message)
    }

    fun parseImportJson(rawJson: String) {
        FamilyTreeJsonCodec.parseFromJson(rawJson)
            .onSuccess { parsed ->
                _showBackupSheet.value = false
                _importPreview.value = parsed
            }
            .onFailure { err ->
                _messages.tryEmit(err.localizedMessage ?: "Could not read JSON file.")
            }
    }

    fun applyImportMerge() {
        val parsed = _importPreview.value ?: return
        val current = currentMembers()
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.mergeFromImport(currentUserId, current, parsed.members)
            _isBusy.value = false
            _importPreview.value = null
            result.onSuccess { summary ->
                _messages.tryEmit(
                    "Merged JSON: ${summary.addedCount} added, ${summary.updatedCount} updated."
                )
            }.onFailure { err ->
                _messages.tryEmit(err.localizedMessage ?: "Merge failed.")
            }
        }
    }

    fun applyImportRestore() {
        val parsed = _importPreview.value ?: return
        val current = currentMembers()
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.restoreFromImport(currentUserId, current, parsed.members)
            _isBusy.value = false
            _importPreview.value = null
            result.onSuccess { count ->
                _messages.tryEmit("Restored $count family member(s) from JSON.")
            }.onFailure { err ->
                _messages.tryEmit(err.localizedMessage ?: "Restore failed.")
            }
        }
    }

    private companion object {
        const val TAG = "FamilyTreeVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
