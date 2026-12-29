package com.hebi.homecrew.ui.screens

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.hebi.homecrew.data.local.HomeCrewDatabase
import com.hebi.homecrew.data.local.HomeCrewRoomRepository
import com.hebi.homecrew.data.local.HomeCrewSnapshot
import com.hebi.homecrew.ui.setup.HouseholdSetup
import com.hebi.homecrew.ui.setup.previewChoresForSetup
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface EditorSaveState {
    data object Idle : EditorSaveState
    data object Saving : EditorSaveState
    data class Success(val id: String) : EditorSaveState
    data class Failure(val message: String) : EditorSaveState
}

class DemoChoreViewModel(
    private val roomRepository: HomeCrewRoomRepository? = null
) : ViewModel() {
    private val _today = MutableStateFlow(LocalDate.now())
    val todayState: StateFlow<LocalDate> = _today.asStateFlow()
    val today: LocalDate get() = _today.value
    private val dateRefreshMutex = Mutex()

    private val _chores = MutableStateFlow(
        if (roomRepository == null) sampleChores(today) else emptyList()
    )
    val chores: StateFlow<List<DemoChore>> = _chores.asStateFlow()

    private val _definitions = MutableStateFlow(
        if (roomRepository == null) choreDefinitions() else emptyList()
    )
    val definitions: StateFlow<List<ChoreDefinition>> = _definitions.asStateFlow()

    internal val restoreStatus = LocalRestoreStatus()

    private val _editor = MutableStateFlow<ChoreEditorDraft?>(null)
    val editor: StateFlow<ChoreEditorDraft?> = _editor.asStateFlow()

    private val _configuredHousehold = MutableStateFlow<HouseholdSetup?>(null)
    val configuredHousehold: StateFlow<HouseholdSetup?> = _configuredHousehold.asStateFlow()

    private val _saveState = MutableStateFlow<EditorSaveState>(EditorSaveState.Idle)
    val saveState: StateFlow<EditorSaveState> = _saveState.asStateFlow()

    private val _loadError = MutableStateFlow<String?>(null)
    val loadError: StateFlow<String?> = _loadError.asStateFlow()

    private val _operationError = MutableStateFlow<String?>(null)
    val operationError: StateFlow<String?> = _operationError.asStateFlow()

    private var loadingHousehold: HouseholdSetup? = null
    private var observeJob: Job? = null
    private val pendingToggles = mutableStateMapOf<String, Unit>()
    private var committedSaveId: String? = null

    fun configureHousehold(setup: HouseholdSetup) {
        val configured = _configuredHousehold.value
        if (configured == setup || loadingHousehold == setup) return
        if (configured != null && configured.selectedTemplateIds == setup.selectedTemplateIds) {
            _configuredHousehold.value = setup
            return
        }
        val repository = roomRepository
        if (repository == null) {
            val initial = previewChoresForSetup(setup, today)
            _chores.value = initial
            _definitions.value = initial.map { it.definition }.distinctBy { it.id }
            _configuredHousehold.value = setup
            return
        }
        loadingHousehold = setup
        _loadError.value = null
        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            try {
                repository.initializeIfNeeded(setup, today)
                applySnapshot(repository.snapshot())
                _configuredHousehold.value = setup
                loadingHousehold = null
                repository.observe().collect(::applySnapshot)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                loadingHousehold = null
                _loadError.value = "저장된 집안일을 불러오지 못했습니다. 다시 시도해 주세요."
            }
        }
    }

    fun retryConfigureHousehold(setup: HouseholdSetup) {
        _configuredHousehold.value = null
        loadingHousehold = null
        configureHousehold(setup)
    }

    private fun applySnapshot(snapshot: HomeCrewSnapshot) {
        _definitions.value = snapshot.definitions
        _chores.value = snapshot.chores
    }

    fun canChangeLocalMembers(): Boolean = pendingToggles.isEmpty() &&
        _saveState.value !is EditorSaveState.Saving && _editor.value == null

    suspend fun refreshAfterLocalMemberChange() {
        roomRepository?.let { applySnapshot(it.snapshot()) }
    }

    fun dismissOperationError() {
        _operationError.value = null
    }

    fun refreshDate(date: LocalDate = LocalDate.now()) {
        if (date == today) return
        val repository = roomRepository
        if (repository == null || _configuredHousehold.value == null) {
            _today.value = date
            return
        }
        viewModelScope.launch {
            dateRefreshMutex.withLock {
                if (date == today) return@withLock
                try {
                    repository.extendUpcoming(date)
                    _today.value = date
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    _operationError.value = "날짜 변경에 따른 반복 일정을 갱신하지 못했습니다. 다시 열어 주세요."
                }
            }
        }
    }

    suspend fun exportLocalBackup(): String {
        val household = checkNotNull(_configuredHousehold.value) { "집 설정을 불러오지 못했습니다." }
        return checkNotNull(roomRepository) { "로컬 저장소가 없습니다." }.exportBackup(household)
    }

    suspend fun restoreLocalBackup(json: String, onReplaced: suspend () -> Unit = {}) {
        val household = checkNotNull(_configuredHousehold.value) { "집 설정을 불러오지 못했습니다." }
        val repository = checkNotNull(roomRepository) { "로컬 저장소가 없습니다." }
        repository.restoreBackup(json, household, today)
        try {
            onReplaced()
        } finally {
            // Room has committed. Even if clearing preferences fails, never expose the old schedule.
            applySnapshot(repository.snapshot())
        }
    }

    fun openEditor(
        definition: ChoreDefinition?,
        members: List<String>,
        startDate: LocalDate? = null
    ) {
        _saveState.value = EditorSaveState.Idle
        committedSaveId = null
        _editor.value = if (definition == null) {
            ChoreEditorDraft(
                startDate = startDate ?: today,
                assignment = ChoreAssignment(members = listOf(members.firstOrNull() ?: "나"))
            )
        } else {
            draftFromDefinition(definition, today, members, _chores.value)
        }
    }

    fun editDraft(change: (ChoreEditorDraft) -> ChoreEditorDraft) {
        _editor.update { current -> current?.let(change) }
    }

    fun discardDraft() {
        _editor.value = null
        committedSaveId = null
        _saveState.value = EditorSaveState.Idle
    }

    internal fun editorError(draft: ChoreEditorDraft, members: List<String>): String? {
        val original = _definitions.value.firstOrNull { it.id == draft.editingId }
        val previous = original?.takeIf { it.recurrence?.mode == ChoreRepeatMode.NONE }?.startDate
        return saveValidationError(draft, members, today, previous)
    }

    fun saveEditorPersisted(members: List<String>) {
        if (_saveState.value is EditorSaveState.Saving ||
            _saveState.value is EditorSaveState.Success
        ) return
        val draft = _editor.value ?: return
        val error = editorError(draft, members)
        if (error != null) {
            _saveState.value = EditorSaveState.Failure(error)
            return
        }
        _saveState.value = EditorSaveState.Saving
        viewModelScope.launch {
            try {
                val repository = roomRepository
                val id = if (repository == null) {
                    saveEditor(members)
                } else {
                    val stableDraft = draft.copy(editingId = committedSaveId ?: draft.editingId)
                    repository.save(stableDraft, members, _chores.value, today).also {
                        committedSaveId = it
                    }
                }
                if (id == null) {
                    _saveState.value = EditorSaveState.Failure("집안일을 저장하지 못했습니다.")
                } else {
                    if (repository != null) applySnapshot(repository.snapshot())
                    _saveState.value = EditorSaveState.Success(id)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _saveState.value = EditorSaveState.Failure(
                    "기기 저장에 실패했습니다. 내용을 유지했으니 다시 시도해 주세요."
                )
            }
        }
    }

    fun acknowledgeEditorSave() {
        if (_saveState.value is EditorSaveState.Success) {
            discardDraft()
        } else if (_saveState.value is EditorSaveState.Failure) {
            _saveState.value = EditorSaveState.Idle
        }
    }

    suspend fun endRepeat(id: String) {
        val repository = checkNotNull(roomRepository)
        repository.endRepeat(id, today)
        applySnapshot(repository.snapshot())
    }

    suspend fun deleteDefinitionPersisted(id: String) {
        val repository = roomRepository
        if (repository == null) {
            deleteDefinition(id)
            return
        }
        repository.delete(id)
        applySnapshot(repository.snapshot())
    }

    fun saveEditor(members: List<String>): String? {
        check(roomRepository == null) { "로컬 저장 모드에서는 saveEditorPersisted를 사용해야 합니다." }
        val draft = _editor.value ?: return null
        if (editorError(draft, members) != null) return null
        val orderedDraft = draft.copy(assignment = draft.assignment.copy(
            members = orderedParticipants(draft.assignment.members, members)
        ))
        val id = draft.editingId ?: "custom-${UUID.randomUUID()}"
        val existing = _chores.value
        val baseline = workloadBaseline(existing, draft, today)
        val instances = previewDraftInstances(orderedDraft.copy(editingId = id), today, baseline)
        val retained = existing.filter { chore ->
            chore.definition.id != id || chore.completed || chore.skipped || chore.date.isBefore(today)
        }
        val retainedIds = retained.map { it.id }.toSet()
        _chores.value = (retained + instances.filterNot { it.id in retainedIds })
            .sortedWith(compareBy({ it.date }, { it.definition.time }, { it.id }))
        val definition = instances.firstOrNull()?.definition ?: ChoreDefinition(
            id = id, name = draft.name.trim(), category = draft.category,
            owner = orderedDraft.assignment.members.first(),
            repeat = repeatDescription(draft.repeat), points = draft.points,
            time = draft.time, description = draft.description.trim(),
            recurrence = draft.repeat, assignment = orderedDraft.assignment, startDate = draft.startDate
        )
        _definitions.update { current ->
            if (current.any { it.id == id }) current.map { if (it.id == id) definition else it }
            else current + definition
        }
        discardDraft()
        return id
    }

    fun deleteDefinition(id: String) {
        check(roomRepository == null) { "로컬 저장 모드에서는 deleteDefinitionPersisted를 사용해야 합니다." }
        _definitions.update { current -> current.filterNot { it.id == id } }
        _chores.update { current -> current.filterNot { it.definition.id == id } }
    }

    fun correctPerformer(expected: DemoChore, replacement: String) {
        val members = _configuredHousehold.value?.members ?: return
        val repository = roomRepository ?: return
        if (!expected.completed || replacement !in members || pendingToggles.put(expected.id, Unit) != null) return
        viewModelScope.launch {
            try {
                repository.correctPerformer(expected, replacement, members)
                applySnapshot(repository.snapshot())
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _operationError.value = "완료자를 변경할 수 없습니다. 최신 기록을 확인해 주세요."
            } finally {
                pendingToggles.remove(expected.id)
            }
        }
    }

    fun toggleSkipped(id: String, reason: String? = null) {
        val repository = roomRepository ?: return
        if (pendingToggles.put(id, Unit) != null) return
        viewModelScope.launch {
            try {
                repository.toggleSkipped(id, reason)
                applySnapshot(repository.snapshot())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _operationError.value = "건너뛰기 상태를 저장하지 못했습니다. 다시 시도해 주세요."
            } finally {
                pendingToggles.remove(id)
            }
        }
    }

    fun toggleCompleted(
        id: String,
        actingMember: String = "나",
        onSaved: ((completedBy: String?, undo: () -> Unit) -> Unit)? = null
    ) {
        val repository = roomRepository
        if (repository == null) {
            val previous = _chores.value.firstOrNull { it.id == id } ?: return
            val nextCompleted = !previous.completed
            val saved = previous.copy(
                completed = nextCompleted,
                completedAtEpochMillis = if (nextCompleted) System.currentTimeMillis() else null,
                completedBy = if (nextCompleted) actingMember else null,
                skippedAtEpochMillis = null,
                skipReason = null
            )
            _chores.update { current -> current.map { if (it.id == id) saved else it } }
            onSaved?.invoke(saved.completedBy) {
                _chores.update { current -> current.map { if (it == saved) previous else it } }
            }
            return
        }
        if (pendingToggles.put(id, Unit) != null) return
        viewModelScope.launch {
            val change = try {
                val saved = repository.toggleCompletedWithUndo(id, actingMember)
                applySnapshot(repository.snapshot())
                saved
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _operationError.value = "완료 상태를 저장하지 못했습니다. 다시 시도해 주세요."
                null
            } finally {
                pendingToggles.remove(id)
            }
            if (change != null) onSaved?.invoke(change.saved.completedBy) {
                undoCompletion(repository, change)
            }
        }
    }

    private fun undoCompletion(
        repository: HomeCrewRoomRepository,
        change: HomeCrewRoomRepository.CompletionChange
    ) {
        val id = change.saved.id
        if (pendingToggles.put(id, Unit) != null) return
        viewModelScope.launch {
            try {
                if (!repository.undoCompletion(change)) {
                    _operationError.value = "완료 기록이 이미 바뀌었습니다. 집안일 상세에서 현재 상태를 확인해 주세요."
                }
                applySnapshot(repository.snapshot())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _operationError.value = "완료 상태를 되돌리지 못했습니다. 다시 시도해 주세요."
            } finally {
                pendingToggles.remove(id)
            }
        }
    }

    class Factory(context: Context) : ViewModelProvider.Factory {
        private val appContext = context.applicationContext

        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(DemoChoreViewModel::class.java))
            return DemoChoreViewModel(
                HomeCrewRoomRepository(HomeCrewDatabase.get(appContext).chores())
            ) as T
        }
    }
}
