package com.hebi.homecrew.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hebi.homecrew.data.cloud.*
import com.hebi.homecrew.ui.theme.ThemeMode
import com.hebi.homecrew.ui.theme.LocalHomeCrewColors
import java.util.UUID
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hebi.homecrew.ui.components.HomeCrewBottomBar
import com.hebi.homecrew.ui.components.HomeTab
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private data class EditorSession(val initial: ChoreEditorDraft, val source: RemoteChore? = null)
private data class DetailTarget(val choreId: String, val occurrenceId: String?)

@Composable
internal fun HomeCrewSharedWorkspace(
    host: HomeCrewSharedHouseholdGateway,
    uid: String,
    home: SharedHouseholdSummary,
    themeMode: ThemeMode,
    onCycleTheme: () -> Unit,
    onManage: () -> Unit,
    onAccount: () -> Unit,
    onLocal: () -> Unit
) {
    val gateway = remember(host) { host.choreGateway() }
    val journal = remember(host, home.id) { host.completionJournal(home.id) }
    var today by remember { mutableStateOf(sharedChoreToday()) }
    var tab by remember { mutableStateOf(HomeTab.HOME) }
    var selected by remember { mutableStateOf(today) }
    var retry by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var active by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            active = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            if (active) today = sharedChoreToday()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    BackHandler(onBack = onManage)
    if (!active) return
    LaunchedEffect(Unit) {
        while (true) {
            today = sharedChoreToday()
            delay(30_000)
        }
    }
    // Page history by month. The active window covers the whole current week and month.
    val history = tab == HomeTab.SCHEDULE && selected < today.minusDays(31)
    val from = if (history) selected.withDayOfMonth(1).minusDays(7) else today.minusDays(62)
    val to = if (history) from.plusDays(48) else today.plusDays(62)
    key(from, to, retry) {
        val stream = remember(gateway, home.id) {
            gateway.observeRange(home.id, from.toEpochDay(), to.toEpochDay())
                .map<RemoteSnapshot, SharedChorePreviewState> {
                    if (it.mayBeStale) SharedChorePreviewState.Offline else SharedChorePreviewState.Ready(it)
                }.catch { cause ->
                    if (cause is CancellationException) throw cause
                    emit(SharedChorePreviewState.Unavailable)
                }
        }
        val state by stream.collectAsState(initial = SharedChorePreviewState.Loading)
        val snap = (state as? SharedChorePreviewState.Ready)?.snapshot
        val board = remember(snap, uid) { snap?.let { sharedBoard(it, uid) } }
        if (board == null) {
            val message = when (state) {
                SharedChorePreviewState.Loading -> "공동 집 접근 권한을 확인하고 있어요."
                SharedChorePreviewState.Offline -> "연결이 끊겨 공동 집 기록을 숨겼어요. 다시 연결하면 권한을 확인해요."
                else -> "이 집을 열 수 없어요. 연결과 참여 상태를 확인해 주세요."
            }
            SpaceMessage(message, onLocal) { retry++ }
        } else SharedBoardContent(board, gateway, home.copy(name = board.snapshot.householdName ?: home.name),
            uid, journal, today, selected, tab, themeMode,
            onDate = { selected = it }, onTab = { tab = it }, onCycleTheme, onManage, onAccount, onLocal,
            retry = { retry++ })
    }
}

@Composable
private fun SharedBoardContent(
    board: SharedBoard,
    gateway: RemoteHouseholdChoreGateway,
    home: SharedHouseholdSummary,
    uid: String,
    journal: HomeCrewCompletionJournal,
    today: LocalDate,
    selected: LocalDate,
    tab: HomeTab,
    themeMode: ThemeMode,
    onDate: (LocalDate) -> Unit,
    onTab: (HomeTab) -> Unit,
    onCycleTheme: () -> Unit,
    onManage: () -> Unit,
    onAccount: () -> Unit,
    onLocal: () -> Unit,
    retry: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val holder = rememberSaveableStateHolder()
    val preview = SharedChorePreviewState.Ready(board.snapshot)
    var viewing by remember { mutableStateOf(board.self) }
    val member = viewing.takeIf { it in board.members } ?: board.self
    var detail by remember { mutableStateOf<DetailTarget?>(null) }
    var editor by remember { mutableStateOf<EditorSession?>(null) }
    var overdue by remember { mutableIntStateOf(0) }
    var completion by remember { mutableStateOf<SharedCompletionState>(SharedCompletionState.Idle) }
    var loaded by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var skipBusy by remember { mutableStateOf(false) }
    var help by remember { mutableStateOf<RemoteCompletionCommand?>(null) }
    val ready = loaded && !failed && !skipBusy && canStartSharedCompletion(preview, completion)
    fun notice(message: String) { scope.launch { snackbar.showSnackbar(message) } }

    fun send(command: RemoteCompletionCommand) {
        if (failed || !loaded || completion is SharedCompletionState.Sending) return
        completion = SharedCompletionState.Sending(command)
        scope.launch {
            try {
                journal.stage(command)
                val result = try {
                    withTimeoutOrNull(35_000) { gateway.recordCompletion(home.id, command) }
                        ?: RemoteCompletionResult.Unknown
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { RemoteCompletionResult.Unknown }
                val next = sharedCompletionResponse(command, result)
                if (next is SharedCompletionState.Notice) journal.remove(command)
                completion = next
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { failed = true }
        }
    }

    LaunchedEffect(journal) {
        try {
            val saved = journal.load()
            loaded = true
            // Retry the original idempotency key only after the server confirmed this membership.
            if (saved != null) send(saved)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { failed = true }
    }
    LaunchedEffect(completion, board.snapshot) {
        val pending = completion as? SharedCompletionState.AwaitingSnapshot ?: return@LaunchedEffect
        val next = reconcileSharedCompletion(pending, preview)
        if (next != pending || board.snapshot.occurrences.none { it.id == pending.command.occurrenceId }) {
            try {
                journal.remove(pending.command)
                completion = if (next == pending) SharedCompletionState.Notice(SharedCompletionNotice.RECHECK) else next
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { failed = true }
        }
    }
    LaunchedEffect(completion) {
        val note = (completion as? SharedCompletionState.Notice)?.type ?: return@LaunchedEffect
        snackbar.showSnackbar(when (note) {
            SharedCompletionNotice.CONFIRMED -> "공동 집에 반영했어요."
            SharedCompletionNotice.REJECTED -> "이 작업을 할 권한이 없어요."
            SharedCompletionNotice.RECHECK -> "서버에서 처리했어요. 해당 날짜를 확인해 주세요."
            else -> "이미 변경된 일정이에요. 최신 기록을 확인해 주세요."
        })
    }
    fun toggle(id: String) {
        if (!ready) return
        val row = board.snapshot.occurrences.singleOrNull { it.id == id } ?: return
        if (!board.canComplete(row)) {
            notice(if (row.skipped) "건너뛰기를 먼저 취소해 주세요." else "완료한 사람이나 소유자만 취소할 수 있어요.")
            return
        }
        val command = newSharedCompletionCommand(preview, completion, id) ?: return
        if (if (row.completed) row.completedByUid != uid else row.assignedUid != uid) help = command
        else send(command)
    }
    fun skip(row: RemoteOccurrence, reason: String?) {
        if (!ready || !board.canSkip(row)) return
        skipBusy = true
        scope.launch {
            try {
                val result = withTimeoutOrNull(35_000) {
                    gateway.recordSkip(home.id, row.id, !row.skipped, row.revision, UUID.randomUUID().toString(), reason)
                }
                notice(if (result is RemoteCompletionResult.Accepted) "일정을 변경했어요."
                    else "결과를 확인하지 못했어요. 최신 일정을 확인해 주세요.")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { notice("연결과 일정 상태를 확인해 주세요.") }
            finally { skipBusy = false }
        }
    }
    fun add(date: LocalDate = today, assignee: String? = null) {
        if (!ready) return
        editor = EditorSession(ChoreEditorDraft(startDate = date,
            assignment = ChoreAssignment(members = listOf(assignee?.takeIf { it in board.members } ?: board.self))))
    }
    fun open(task: DemoChore) { detail = DetailTarget(task.definition.id, task.id) }
    val currentEditor = editor
    val currentDetail = detail
    if (currentEditor != null) {
        SharedEditor(board, gateway, home.id, today, currentEditor.initial, currentEditor.source,
            onClose = { editor = null }, onSaved = {
                editor = null
                detail = null
                notice("공동 집에 저장했어요.")
            })
        return
    }
    BackHandler(enabled = currentDetail != null) { detail = null }
    Scaffold(
        containerColor = LocalHomeCrewColors.current.background,
        topBar = {
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = onManage, modifier = Modifier.weight(1f)) {
                        Text("공동 집 · " + home.name, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                    TextButton(onClick = onAccount) { Text("계정") }
                    TextButton(onClick = onLocal) { Text("이 기기") }
                }
                when {
                    failed -> TextButton(onClick = retry) { Text("요청을 확인하지 못했어요 · 다시 연결") }
                    completion is SharedCompletionState.Uncertain -> TextButton(onClick = {
                        retrySharedCompletionCommand(preview, completion)?.let(::send)
                    }) { Text("완료 결과 확인 중 · 같은 요청 다시 확인") }
                    !ready -> Text("서버 결과 확인 중", style = MaterialTheme.typography.bodySmall)
                    tab == HomeTab.SCHEDULE && selected > today.plusDays(62) ->
                        Text("오늘부터 62일 뒤까지 일정이 생성돼요.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        bottomBar = { if (currentDetail == null) HomeCrewBottomBar(selectedTab = tab, onTabSelected = onTab) },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            if (currentDetail != null) {
                SharedDetail(board, currentDetail, gateway, home.id, ready,
                    onEdit = { editor = EditorSession(board.draft(it), it) },
                    onBack = { detail = null }, onToggle = ::toggle, onSkip = ::skip,
                    onMessage = ::notice)
            } else holder.SaveableStateProvider(tab.name) {
                when (tab) {
                    HomeTab.HOME -> HomeCrewHomeScreen(
                        today, board.rows, member, themeMode, { viewing = it }, ::toggle, ::open,
                        { add() }, onCycleTheme, onOpenSettings = onManage, householdName = home.name,
                        members = board.members, hasRegisteredChores = board.definitions.isNotEmpty(),
                        onOpenOverdue = { overdue++; onTab(HomeTab.CHORES) })
                    HomeTab.SCHEDULE -> HomeCrewScheduleScreen(
                        today, board.rows, board.members, ::toggle, ::open, ::add, selected, onDate)
                    HomeTab.CHORES -> HomeCrewChoresScreen(
                        today, board.rows, onDetails = { d, id -> detail = DetailTarget(d.id, id) },
                        onAdd = { add() }, definitions = board.definitions, members = board.members,
                        onDataManagement = onManage, openOverdueRequest = overdue,
                        managementLabel = "구성원과 초대 관리")
                    HomeTab.STATS -> HomeCrewStatsScreen(today = today, chores = board.rows, members = board.members)
                }
            }
        }
    }
    help?.let { command ->
        val row = board.rows.singleOrNull { it.id == command.occurrenceId }
        AlertDialog(onDismissRequest = { help = null },
            title = { Text(if (command.completed) "대신 완료할까요?" else "완료 기록을 정정할까요?") },
            text = { Text((row?.definition?.name ?: "집안일") + if (command.completed)
                " 완료자로 " + board.self + " 님이 기록돼요." else "의 기존 완료 기록이 취소돼요.") },
            confirmButton = {
                TextButton(enabled = ready && row != null, onClick = { help = null; send(command) }) {
                    Text(if (command.completed) "대신 완료" else "완료 취소")
                }
            }, dismissButton = { TextButton(onClick = { help = null }) { Text("닫기") } })
    }
}

@Composable
private fun SharedDetail(
    board: SharedBoard,
    target: DetailTarget,
    gateway: RemoteHouseholdChoreGateway,
    householdId: String,
    enabled: Boolean,
    onEdit: (RemoteChore) -> Unit,
    onBack: () -> Unit,
    onToggle: (String) -> Unit,
    onSkip: (RemoteOccurrence, String?) -> Unit,
    onMessage: (String) -> Unit
) {
    val source = board.snapshot.chores.firstOrNull { it.id == target.choreId }
    if (source == null) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            TextButton(onClick = onBack) { Text("목록으로") }
            Text("이 집안일을 더 이상 볼 수 없어요.")
        }
        return
    }
    val dates = board.rows.filter { it.definition.id == target.choreId }
    var selected by remember(target) { mutableStateOf(target.occurrenceId ?: dates.firstOrNull {
        !it.date.isBefore(sharedChoreToday()) }?.id ?: dates.lastOrNull()?.id) }
    val row = dates.singleOrNull { it.id == selected }
    val occurrence = board.snapshot.occurrences.singleOrNull { it.id == row?.id }
    var reason by remember(selected) { mutableStateOf("") }
    var skipping by remember(selected) { mutableStateOf(false) }
    var end by remember(source) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = onBack) { Text("목록으로") }
        Text(source.name, style = MaterialTheme.typography.headlineSmall)
        Text(listOf(source.category, source.scheduledTime, (if (source.ended) "반복 종료"
            else repeatDescription(board.draft(source).repeat))).filter(String::isNotBlank).joinToString(" · "))
        if (source.description.isNotBlank()) Text(source.description)
        if (row != null && occurrence != null) {
            Text(koreanDateLabel(row.date) + " · " + row.definition.owner + " 담당 · " + row.definition.points + "점")
            Text(when {
                row.completed -> "완료한 사람 · " + row.completedBy
                row.skipped -> "건너뜀 " + row.skipReason.orEmpty()
                else -> "예정"
            })
            if (board.canComplete(occurrence)) {
                Button(onClick = { onToggle(occurrence.id) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                    Text(if (row.completed) "완료 취소" else if (row.definition.owner == board.self) "이번 일정 완료" else "대신 완료")
                }
            }
            if (board.canSkip(occurrence)) {
                TextButton(enabled = enabled, onClick = {
                    if (row.skipped) onSkip(occurrence, null) else skipping = true
                }) { Text(if (row.skipped) "건너뛰기 취소" else "이번 일정 건너뛰기") }
                if (skipping) AlertDialog(
                    onDismissRequest = { skipping = false }, title = { Text("이번 일정을 건너뛸까요?") },
                    text = {
                        OutlinedTextField(value = reason, onValueChange = { reason = it.take(120) },
                            label = { Text("사유 (선택) · 구성원에게 공개") })
                    }, confirmButton = {
                        TextButton(enabled = enabled && !row.skipped, onClick = {
                            skipping = false
                            onSkip(occurrence, reason.trim().ifBlank { null })
                        }) { Text("건너뛰기") }
                    }, dismissButton = { TextButton(onClick = { skipping = false }) { Text("취소") } })
            }
        } else Text("선택한 회차가 없어요. 다른 날짜를 선택해 주세요.")
        if (board.canEdit(source)) {
            OutlinedButton(onClick = { onEdit(source) }, enabled = enabled) { Text("집안일 수정") }
            if (source.schedule != null) TextButton(onClick = { end = true }, enabled = enabled) { Text("반복 종료") }
        } else if (source.ended && board.owner) {
            TextButton(onClick = { end = true }, enabled = enabled) { Text("종료된 일정의 남은 회차 정리") }
        }
        if (end) SharedEditConfirmation(gateway, householdId,
            source.copy(ended = true, schedule = null), board.owner, cleanup = source.ended,
            onDismiss = { end = false }, onSaved = { end = false; onMessage("향후 일정을 반영했어요.") })
        if (dates.isNotEmpty()) Text("조회 범위의 일정", style = MaterialTheme.typography.titleMedium)
        dates.forEach { item ->
            TextButton(onClick = { selected = item.id }, modifier = Modifier.fillMaxWidth()) {
                Text(listOf(item.date.toString(), item.definition.owner,
                    if (item.completed) "완료" else if (item.skipped) "건너뜀" else "예정",
                    if (item.id == selected) "선택됨" else "").filter(String::isNotBlank).joinToString(" · "))
            }
        }
    }
}
