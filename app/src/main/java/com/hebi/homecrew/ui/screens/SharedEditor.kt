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
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private enum class SharedPage { FORM, REPEAT, ASSIGNMENT }

@Composable
internal fun SharedEditor(
    board: SharedBoard, gateway: RemoteHouseholdChoreGateway, householdId: String,
    today: LocalDate, initial: ChoreEditorDraft, source: RemoteChore?,
    onClose: () -> Unit, onSaved: () -> Unit
) {
    var page by remember { mutableStateOf(SharedPage.FORM) }
    var draft by remember { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    var discard by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var proposal by remember { mutableStateOf<RemoteChore?>(null) }
    val originalRoster = remember { board.snapshot.members }
    val request = remember { UUID.randomUUID().toString() }
    val scope = rememberCoroutineScope()
    val retained = retainedEditorDays(draft, today, board.rows)
    val baseline = workloadBaseline(board.rows, draft, today)
    fun back() {
        if (saving) return
        if (page != SharedPage.FORM) page = SharedPage.FORM
        else if (draft != initial) discard = true
        else onClose()
    }
    BackHandler { back() }
    fun save() {
        if (saving) return
        error = when {
            board.snapshot.members != originalRoster -> "구성원이 바뀌었어요. 닫고 다시 시작해 주세요."
            source != null && board.snapshot.chores.none { it.id == source.id && it.revision == source.revision } ->
                "다른 사람이 수정했어요. 닫고 최신 일정을 확인해 주세요."
            source == null && !canCreateScheduleChore(draft.startDate, today) ->
                "오늘부터 62일 뒤까지 날짜를 선택해 주세요."
            else -> validationError(draft, board.members)
        }
        if (error != null) return
        val rule = board.remoteSchedule(draft)
        if (source != null) {
            proposal = source.copy(name = draft.name.trim(), category = draft.category,
                description = draft.description.trim(), points = draft.points, scheduledTime = draft.time,
                schedule = rule, assigneeUid = rule.memberUids.first())
            return
        }
        saving = true
        val submitted = draft
        scope.launch {
            try {
                val result = withTimeoutOrNull(35_000) {
                    gateway.createScheduledChore(householdId, request, submitted.name.trim(),
                        submitted.category, submitted.description.trim(), submitted.points, submitted.time, rule)
                }
                if (result != null) onSaved()
                else error = "저장 결과를 확인 중이에요. 다시 누르면 같은 요청으로 확인해요."
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = "저장하지 못했어요. 연결과 담당자를 확인하고 다시 시도해 주세요." }
            finally { saving = false }
        }
    }
    when (page) {
        SharedPage.FORM -> HomeCrewChoreFormScreen(
            draft, today, board.members, onChange = { draft = it; error = null },
            onRepeat = { page = SharedPage.REPEAT }, onAssignment = { page = SharedPage.ASSIGNMENT },
            onSave = ::save, onBack = ::back, error = error, baseline = baseline, saving = saving, retained = retained)
        SharedPage.REPEAT -> HomeCrewRepeatScreen(
            initial = draft.repeat, startDate = draft.startDate, today = today, retained = retained,
            onApply = { draft = draft.copy(repeat = it); error = null; page = SharedPage.FORM }, onBack = ::back)
        SharedPage.ASSIGNMENT -> HomeCrewAssignmentScreen(
            draft = draft, today = today, members = board.members, baseline = baseline, retained = retained,
            onApply = { draft = draft.copy(assignment = it); error = null; page = SharedPage.FORM }, onBack = ::back)
    }
    proposal?.let {
        SharedEditConfirmation(gateway, householdId, it, board.owner,
            onDismiss = { proposal = null }, onSaved = onSaved)
    }
    if (discard) AlertDialog(
        onDismissRequest = { discard = false }, title = { Text("작성한 내용을 버릴까요?") },
        confirmButton = { TextButton(onClick = onClose) { Text("버리고 닫기") } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text("계속 작성") } })
}

@Composable
internal fun SharedEditConfirmation(
    gateway: RemoteHouseholdChoreGateway,
    householdId: String,
    proposal: RemoteChore,
    owner: Boolean,
    cleanup: Boolean = false,
    onDismiss: () -> Unit,
    onSaved: () -> Unit
) {
    var preview by remember(proposal) { mutableStateOf<RemoteFutureSchedulePreview?>(null) }
    var error by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var apply by remember { mutableStateOf(cleanup || (proposal.ended && owner)) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(proposal) {
        try {
            preview = withTimeoutOrNull(30_000) {
                if (cleanup) gateway.previewFutureSchedule(householdId, proposal.id, proposal.revision)
                else gateway.previewChoreEdit(householdId, proposal)
            }
            error = preview == null
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { error = true }
    }
    AlertDialog(onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (proposal.ended) "반복을 종료할까요?" else "변경될 일정을 확인해 주세요") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (error) Text("최신 일정을 확인하지 못했어요. 닫고 다시 시도해 주세요.")
                else if (preview == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else preview?.let { p ->
                    Text("새 일정 " + p.created + "개 · 유지되는 기록 " + p.protectedCount + "개")
                    Text("오늘과 지난 기록, 완료하거나 건너뛴 회차는 유지돼요.")
                    if (owner && !cleanup && !proposal.ended) {
                        Row {
                            Checkbox(checked = apply, enabled = !busy, onCheckedChange = { apply = it })
                            Text("이미 배정된 미래 일정에도 반영", modifier = Modifier.padding(top = 12.dp))
                        }
                    }
                    if (owner && apply) {
                        Text("취소 " + p.cancelled + "개 · 재배정 " + p.reassigned + "개 · 복원 " +
                            p.restored + "개 · 점수 변경 " + p.reweighted + "개")
                        p.changes.take(5).forEach { change ->
                            Text(LocalDate.ofEpochDay(change.date).toString() + " · " +
                                when (change.type) {
                                    "CANCEL" -> "취소"
                                    "RESTORE" -> "복원"
                                    "REWEIGHT" -> "점수 변경"
                                    else -> "배정 변경"
                                })
                        }
                        if (p.balancedDeferred > 0) Text("균형 배정 보류 " + p.balancedDeferred + "개")
                    } else Text("기존 회차는 그대로 남아요. 소유자만 미래 회차를 한꺼번에 변경할 수 있어요.")
                }
            }
        }, confirmButton = {
            TextButton(enabled = !busy && !error && preview != null, onClick = {
                val digest = preview?.digest ?: return@TextButton
                busy = true
                scope.launch {
                    try {
                        val confirmed = withTimeoutOrNull(35_000) {
                            if (cleanup) gateway.applyFutureSchedule(householdId, proposal.id, proposal.revision, digest)
                            else gateway.updateChore(householdId, proposal, digest, owner && apply)
                            true
                        }
                        if (confirmed == true) onSaved() else error = true
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { error = true }
                    finally { busy = false }
                }
            }) { Text(if (busy) "저장 중" else "변경 적용") }
        }, dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("닫기") } })
}
