package com.hebi.homecrew.ui.screens


import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.delay
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hebi.homecrew.ui.components.HomeCrewBottomBar
import com.hebi.homecrew.ui.components.HomeTab
import com.hebi.homecrew.ui.setup.HouseholdSetup
import com.hebi.homecrew.ui.theme.LocalHomeCrewColors
import com.hebi.homecrew.ui.theme.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private enum class ChorePage { MAIN, DETAIL, FORM, REPEAT, ASSIGNMENT, SETTINGS, DATA }

@Composable
fun HomeCrewMainScreens(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    householdSetup: HouseholdSetup? = null,
    onHouseholdChange: (HouseholdSetup) -> Boolean = { false },
    viewModel: DemoChoreViewModel = viewModel(
        factory = DemoChoreViewModel.Factory(LocalContext.current.applicationContext)
    ),
    onLocalMemberChange: suspend (String, String?) -> String? = { _, _ -> "구성원 변경을 지원하지 않는 화면입니다." }
) {
    val palette = LocalHomeCrewColors.current
    val reminderContext = LocalContext.current.applicationContext
    val chores by viewModel.chores.collectAsState()
    val definitions by viewModel.definitions.collectAsState()
    val editor by viewModel.editor.collectAsState()
    val configuredHousehold by viewModel.configuredHousehold.collectAsState()
    val loadError by viewModel.loadError.collectAsState()
    val operationError by viewModel.operationError.collectAsState()
    val saveState by viewModel.saveState.collectAsState()
    val currentDate by viewModel.todayState.collectAsState()
    val retained = remember(editor?.editingId, chores, currentDate) {
        editor?.let { retainedEditorDays(it, currentDate, chores) }.orEmpty()
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshDate(LocalDate.now())
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        viewModel.refreshDate(LocalDate.now())
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(viewModel) {
        while (true) {
            val now = ZonedDateTime.now()
            val midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
            delay(Duration.between(now, midnight).toMillis().coerceIn(1_000L, 60_000L))
            viewModel.refreshDate(LocalDate.now())
        }
    }
    val memberNames = householdSetup?.members ?: listOf("나", "지민")

    LaunchedEffect(householdSetup) {
        householdSetup?.let(viewModel::configureHousehold)
    }
    if (householdSetup != null &&
        configuredHousehold?.selectedTemplateIds != householdSetup.selectedTemplateIds
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (loadError == null) {
                CircularProgressIndicator()
            } else {
                androidx.compose.foundation.layout.Column(
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(loadError.orEmpty())
                    TextButton(onClick = { viewModel.retryConfigureHousehold(householdSetup) }) {
                        Text("다시 시도")
                    }
                }
            }
        }
        return
    }

    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val saveableStateHolder = rememberSaveableStateHolder()
    var quickCompletionFeedback by remember { mutableStateOf<Job?>(null) }

    var tab by rememberSaveable { mutableStateOf(HomeTab.HOME) }
    var openOverdueRequest by rememberSaveable { mutableIntStateOf(0) }
    var currentMember by rememberSaveable {
        mutableStateOf(householdSetup?.defaultMember ?: "나")
    }
    LaunchedEffect(memberNames) {
        if (currentMember !in memberNames) currentMember = householdSetup?.defaultMember ?: memberNames.first()
    }
    var page by rememberSaveable { mutableStateOf(ChorePage.MAIN) }
    var dataFromSettings by rememberSaveable { mutableStateOf(false) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedOccurrenceId by rememberSaveable { mutableStateOf<String?>(null) }
    var editorOrigin by rememberSaveable { mutableStateOf(ChorePage.MAIN) }
    var initialEditor by remember { mutableStateOf<ChoreEditorDraft?>(null) }
    var formError by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    var pageError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(page) {
        if (page != ChorePage.MAIN) quickCompletionFeedback?.cancel()
    }

    LaunchedEffect(saveState) {
        when (val state = saveState) {
            is EditorSaveState.Success -> {
                detailId = state.id
                selectedOccurrenceId = null
                page = ChorePage.DETAIL
                formError = null
                viewModel.acknowledgeEditorSave()
            }
            is EditorSaveState.Failure -> {
                formError = state.message
                viewModel.acknowledgeEditorSave()
            }
            else -> Unit
        }
    }

    LaunchedEffect(page, editor) {
        if (page in listOf(ChorePage.FORM, ChorePage.REPEAT, ChorePage.ASSIGNMENT)
            && editor == null
        ) {
            page = ChorePage.MAIN
            formError = null
            confirmDiscard = false
        }
    }

    fun finishEditor() {
        viewModel.discardDraft()
        formError = null
        initialEditor = null
        page = editorOrigin
    }

    fun requestFormBack() {
        if (saveState is EditorSaveState.Saving) return
        if (editor != null && editor != initialEditor) confirmDiscard = true
        else finishEditor()
    }

    fun openAdd(startDate: java.time.LocalDate? = null, preferredMember: String? = null) {
        val member = preferredMember?.takeIf { it in memberNames } ?: currentMember
        viewModel.openEditor(
            null, listOf(member) + memberNames.filter { it != member }, startDate
        )
        initialEditor = viewModel.editor.value
        editorOrigin = ChorePage.MAIN
        formError = null
        page = ChorePage.FORM
    }

    fun openDetails(task: DemoChore) {
        detailId = task.definition.id
        selectedOccurrenceId = task.id
        page = ChorePage.DETAIL
    }

    fun quickToggleCompletion(id: String) {
        val task = chores.firstOrNull { it.id == id } ?: return
        viewModel.toggleCompleted(id, currentMember) { completedBy, undo ->
            if (page != ChorePage.MAIN) return@toggleCompleted
            quickCompletionFeedback?.cancel()
            quickCompletionFeedback = scope.launch {
                val message = if (completedBy != null) "${task.definition.name} · 완료자 $completedBy"
                    else "${task.definition.name} · 완료 기록 취소"
                val result = snackbar.showSnackbar(
                    message = message,
                    actionLabel = "실행 취소",
                    duration = SnackbarDuration.Short
                )
                if (result == SnackbarResult.ActionPerformed) undo()
            }
        }
    }

    fun openEdit() {
        val definition = definitions.firstOrNull { it.id == detailId } ?: return
        viewModel.openEditor(definition, memberNames)
        initialEditor = viewModel.editor.value
        editorOrigin = ChorePage.DETAIL
        formError = null
        page = ChorePage.FORM
    }

    fun back() {
        if (saveState is EditorSaveState.Saving) return
        when (page) {
            ChorePage.REPEAT, ChorePage.ASSIGNMENT -> page = ChorePage.FORM
            ChorePage.FORM -> requestFormBack()
            ChorePage.DATA -> page = if (dataFromSettings) ChorePage.SETTINGS else ChorePage.MAIN
            ChorePage.DETAIL, ChorePage.SETTINGS -> page = ChorePage.MAIN
            ChorePage.MAIN -> Unit
        }
    }

    BackHandler(enabled = page != ChorePage.MAIN, onBack = ::back)

    when (page) {
        ChorePage.MAIN -> {
            Scaffold(
                containerColor = palette.background,
                bottomBar = {
                    // Reserve the measured undo bar height even if the user changes tabs.
                    Column {
                        SnackbarHost(hostState = snackbar)
                        HomeCrewBottomBar(selectedTab = tab, onTabSelected = { tab = it })
                    }
                }
            ) { contentPadding ->
                Box(Modifier.fillMaxSize().padding(contentPadding).consumeWindowInsets(contentPadding)) {
                    saveableStateHolder.SaveableStateProvider(tab.name) {
                        when (tab) {
                            HomeTab.HOME -> HomeCrewHomeScreen(
                                today = currentDate,
                                chores = chores,
                                currentMember = currentMember,
                                themeMode = themeMode,
                                onMemberSelected = { currentMember = it },
                                onToggle = ::quickToggleCompletion,
                                onDetails = ::openDetails,
                                onAdd = { openAdd() },
                                onCycleTheme = {
                                    onThemeModeChange(
                                        ThemeMode.entries[(themeMode.ordinal + 1) % ThemeMode.entries.size]
                                    )
                                },
                                householdName = householdSetup?.homeName ?: "우리 집",
                                members = memberNames,
                                onOpenSettings = { page = ChorePage.SETTINGS },
                                hasRegisteredChores = definitions.isNotEmpty(),
                                canShowPlayUpdate = {
                                    page == ChorePage.MAIN && tab == HomeTab.HOME && !confirmDiscard &&
                                        pageError == null && operationError == null && loadError == null &&
                                        editor == null && saveState !is EditorSaveState.Saving &&
                                        viewModel.canChangeLocalMembers() && snackbar.currentSnackbarData == null
                                },
                                onOpenOverdue = {
                                    openOverdueRequest++
                                    tab = HomeTab.CHORES
                                }
                            )
                            HomeTab.SCHEDULE -> HomeCrewScheduleScreen(
                                today = currentDate,
                                chores = chores,
                                members = memberNames,
                                onToggle = ::quickToggleCompletion,
                                onDetails = ::openDetails,
                                onAddForDate = { date, member -> openAdd(date, member) }
                            )
                            HomeTab.CHORES -> HomeCrewChoresScreen(
                                today = currentDate,
                                chores = chores,
                                onDetails = { definition, occurrenceId ->
                                    detailId = definition.id
                                    selectedOccurrenceId = occurrenceId
                                    page = ChorePage.DETAIL
                                },
                                onAdd = { openAdd() },
                                definitions = definitions,
                                members = memberNames,
                                onDataManagement = { dataFromSettings = false; page = ChorePage.DATA },
                                openOverdueRequest = openOverdueRequest
                            )
                            HomeTab.STATS -> HomeCrewStatsScreen(
                                today = currentDate, chores = chores, members = memberNames
                            )
                        }
                    }
                }
            }
        }
        ChorePage.SETTINGS -> {
            if (householdSetup != null) {
                HomeCrewSettingsScreen(
                    household = householdSetup,
                    assignedMembers = (definitions.flatMap { listOf(it.owner) + it.assignment?.members.orEmpty() } +
                        chores.map { it.definition.owner } + chores.mapNotNull { it.completedBy }).toSet(),
                    themeMode = themeMode,
                    onThemeModeChange = onThemeModeChange,
                    onSave = { updated ->
                        val saved = onHouseholdChange(updated)
                        if (saved && updated.defaultMember != householdSetup.defaultMember) {
                            currentMember = updated.defaultMember
                        }
                        saved
                    },
                    onMemberChange = { member, replacement ->
                        if (!viewModel.canChangeLocalMembers()) "진행 중인 집안일 저장이 끝난 뒤 다시 시도해 주세요."
                        else {
                            val result = onLocalMemberChange(member, replacement)
                            if (result == null) {
                                if (currentMember == member && replacement != null) currentMember = replacement
                                viewModel.refreshAfterLocalMemberChange()
                            }
                            result
                        }
                    },
                    onBack = { page = ChorePage.MAIN },
                    onOpenDataManagement = { dataFromSettings = true; page = ChorePage.DATA }
                )
            }
        }
        ChorePage.DETAIL -> {
            val definition = definitions.firstOrNull { it.id == detailId }
            if (definition != null) {
                HomeCrewChoreDetailScreen(
                    definition = definition,
                    chores = chores,
                    today = currentDate,
                    selectedOccurrenceId = selectedOccurrenceId,
                    actingMember = currentMember,
                    members = memberNames,
                    onCorrectPerformer = viewModel::correctPerformer,
                    onEndRepeat = {
                        scope.launch {
                            try {
                                viewModel.endRepeat(definition.id)
                                selectedOccurrenceId = null
                                page = ChorePage.MAIN
                                snackbar.showSnackbar("오늘 일정과 기존 기록을 남기고 반복을 종료했습니다.")
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                                pageError = "반복을 종료하지 못했습니다. 다시 시도해 주세요."
                            }
                        }
                    },
                    onBack = { page = ChorePage.MAIN },
                    onEdit = ::openEdit,
                    onToggle = { id -> viewModel.toggleCompleted(id, currentMember) },
                    onSkip = { id, reason -> viewModel.toggleSkipped(id, reason) },
                    onSelectOccurrence = { selectedOccurrenceId = it },
                    onDelete = {
                        scope.launch {
                            try {
                                viewModel.deleteDefinitionPersisted(definition.id)
                                com.hebi.homecrew.reminder.HomeCrewChoreReminders.set(reminderContext, definition.id, false)
                                detailId = null
                                selectedOccurrenceId = null
                                tab = HomeTab.CHORES
                                page = ChorePage.MAIN
                                snackbar.showSnackbar("집안일과 관련 기록을 기기에서 삭제했습니다.")
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                pageError = "집안일을 삭제하지 못했습니다. 다시 시도해 주세요."
                            }
                        }
                    }
                )
            } else {
                TextButton(onClick = { page = ChorePage.MAIN }) {
                    Text("집안일을 찾을 수 없습니다. 목록으로 돌아가기")
                }
            }
        }
        ChorePage.DATA -> {
            HomeCrewLocalDataScreen(
                viewModel = viewModel,
                onBack = { page = if (dataFromSettings) ChorePage.SETTINGS else ChorePage.MAIN }
            )
        }
        ChorePage.FORM -> {
            val draft = editor
            if (draft != null) {
                HomeCrewChoreFormScreen(
                    draft = draft,
                    today = currentDate,
                    members = memberNames,
                    onChange = { updated ->
                        viewModel.editDraft { updated }
                        formError = null
                    },
                    onRepeat = { page = ChorePage.REPEAT },
                    onAssignment = { page = ChorePage.ASSIGNMENT },
                    onSave = {
                        if (saveState !is EditorSaveState.Saving) {
                            val error = viewModel.editorError(draft, memberNames)
                            if (error != null) {
                                formError = error
                            } else {
                                formError = null
                                viewModel.saveEditorPersisted(memberNames)
                            }
                        }
                    },
                    onBack = ::requestFormBack,
                    error = formError,
                    saving = saveState is EditorSaveState.Saving,
                    retained = retained,
                    baseline = workloadBaseline(chores, draft, currentDate)
                )
            }
        }
        ChorePage.REPEAT -> {
            val draft = editor
            if (draft != null) {
                HomeCrewRepeatScreen(
                    initial = draft.repeat,
                    retained = retained,
                    startDate = draft.startDate,
                    today = currentDate,
                    onApply = { repeat ->
                        viewModel.editDraft { it.copy(repeat = repeat) }
                        formError = null
                        page = ChorePage.FORM
                    },
                    onBack = { page = ChorePage.FORM }
                )
            }
        }
        ChorePage.ASSIGNMENT -> {
            val draft = editor
            if (draft != null) {
                val baseline = workloadBaseline(chores, draft, currentDate)
                HomeCrewAssignmentScreen(
                    draft = draft,
                    today = currentDate,
                    members = memberNames,
                    baseline = baseline,
                    retained = retained,
                    onApply = { assignment ->
                        viewModel.editDraft { it.copy(assignment = assignment) }
                        formError = null
                        page = ChorePage.FORM
                    },
                    onBack = { page = ChorePage.FORM }
                )
            }
        }
    }

    if (pageError != null || operationError != null) {
        AlertDialog(
            onDismissRequest = {
                pageError = null
                viewModel.dismissOperationError()
            },
            title = { Text("작업 처리 오류") },
            text = { Text(pageError ?: operationError.orEmpty()) },
            confirmButton = {
                TextButton(onClick = {
                    pageError = null
                    viewModel.dismissOperationError()
                }) { Text("확인") }
            }
        )
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("작성 내용을 취소할까요?") },
            text = { Text("저장하지 않은 집안일 변경사항이 사라집니다.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    finishEditor()
                }) { Text("변경사항 버리기", color = palette.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) { Text("계속 작성") }
            }
        )
    }
}
