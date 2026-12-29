package com.hebi.homecrew.ui.screens

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.hebi.homecrew.R
import com.hebi.homecrew.data.local.HomeCrewLocalBackup
import com.hebi.homecrew.reminder.HomeCrewChoreReminders
import com.hebi.homecrew.ui.components.HomeCrewPrimaryButton
import com.hebi.homecrew.ui.components.HomeCrewSecondaryButton
import com.hebi.homecrew.ui.theme.HomeCrewDimensions
import com.hebi.homecrew.ui.theme.homeCrewFormWidth
import com.hebi.homecrew.ui.theme.LocalHomeCrewColors
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Only confirmed restores outlive the screen. Never put backup contents in saved instance state.
internal class LocalRestoreStatus {
    var running by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var failed by mutableStateOf(false)
        private set

    fun dismiss() {
        if (!running) message = null
    }

    fun start(model: DemoChoreViewModel, context: Context, data: String) {
        if (running) return
        val app = context.applicationContext
        running = true
        failed = false
        message = "집안일 기록을 복원하는 중…"
        model.viewModelScope.launch {
            var replaced = false
            var remindersCleared = false
            try {
                withContext(NonCancellable) {
                    model.restoreLocalBackup(data) {
                        replaced = true
                        HomeCrewChoreReminders.recoverAfterRestore(app)
                        remindersCleared = true
                    }
                }
                message = "복원했습니다. 집안일별 알림은 상세에서 다시 켜 주세요."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failed = true
                message = when {
                    remindersCleared -> "집안일은 복원됐지만 화면을 갱신하지 못했습니다. 앱을 다시 열어 주세요."
                    replaced -> "집안일은 복원됐지만 알림 정리가 끝나지 않았습니다. 앱을 다시 열어 주세요."
                    error is IllegalArgumentException -> error.message ?: "백업 파일을 확인해 주세요."
                    else -> "복원하지 못했습니다. 백업 파일과 기기 저장 공간을 확인해 주세요."
                }
            } finally {
                running = false
            }
        }
    }
}

@Composable
private fun BackupNotice(text: String, isError: Boolean = false) {
    val palette = LocalHomeCrewColors.current
    Text(
        text = text,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyMedium,
        color = if (isError) palette.error else palette.muted
    )
}

@Composable
fun HomeCrewLocalDataScreen(
    viewModel: DemoChoreViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val palette = LocalHomeCrewColors.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var transferring by remember { mutableStateOf(false) }
    var pendingRestore by remember { mutableStateOf<String?>(null) }
    val restore = viewModel.restoreStatus
    val busy = transferring || restore.running
    val leave: () -> Unit = {
        if (!busy) {
            restore.dismiss()
            onBack()
        }
    }
    BackHandler { leave() }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null && !busy) {
            restore.dismiss()
            scope.launch {
                transferring = true
                failed = false
                exporting = true
                message = "백업 파일을 저장하는 중…"
                try {
                    val data = viewModel.exportLocalBackup()
                    withContext(Dispatchers.IO) {
                        val stream = checkNotNull(context.contentResolver.openOutputStream(uri)) {
                            "파일을 열 수 없습니다."
                        }
                        stream.bufferedWriter(Charsets.UTF_8).use { it.write(data) }
                    }
                    message = "집안일 백업 파일을 저장했습니다."
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed = true
                    message = "백업 파일을 저장하지 못했습니다. 저장 위치를 확인하고 다시 시도해 주세요."
                } finally {
                    transferring = false
                }
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null && !busy) {
            restore.dismiss()
            scope.launch {
                transferring = true
                failed = false
                exporting = false
                message = "백업 파일을 읽는 중…"
                try {
                    pendingRestore = withContext(Dispatchers.IO) {
                        val stream = checkNotNull(context.contentResolver.openInputStream(uri)) {
                            "파일을 열 수 없습니다."
                        }
                        stream.use(HomeCrewLocalBackup::read)
                    }
                    message = null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed = true
                    pendingRestore = null
                    message = "백업 파일을 읽지 못했습니다. 16MB 이하의 JSON 파일인지 확인해 주세요."
                } finally {
                    transferring = false
                }
            }
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = palette.background, contentColor = palette.ink) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).homeCrewFormWidth(),
            contentPadding = PaddingValues(
                horizontal = HomeCrewDimensions.screenPadding,
                vertical = HomeCrewDimensions.space16
            ),
            verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space16)
        ) {
            item {
                ScreenHeader(
                    title = "로컬 데이터 관리",
                    subtitle = "집안일 기록 백업·복원",
                    onBack = leave,
                    backEnabled = !busy
                )
            }
            item {
                BorderedSection {
                    Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space12)) {
                        SectionHeading("백업")
                        Text(
                            "집안일과 반복·담당 설정, 완료·건너뛰기 기록을 JSON 파일에 저장합니다. " +
                                "선택한 위치에만 저장하며 외부로 자동 전송하지 않습니다.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "백업 파일은 암호화되지 않습니다. 개인정보가 포함될 수 있으니 보관과 공유에 주의해 주세요.",
                            style = MaterialTheme.typography.bodyMedium, color = palette.muted
                        )
                        HomeCrewPrimaryButton(
                            text = "백업 파일 저장",
                            enabled = !busy,
                            onClick = {
                                val appName = context.getString(R.string.app_name)
                                exportLauncher.launch("$appName-${LocalDate.now()}.json")
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (exporting) message?.let { BackupNotice(it, failed) }
                    }
                }
            }
            item {
                BorderedSection {
                    Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space12)) {
                        SectionHeading("복원")
                        Text(
                            "집 이름과 구성원 순서가 같은 백업만 복원할 수 있습니다. " +
                                "현재 집안일과 모든 회차 기록이 백업 내용으로 교체되고 집안일별 알림은 꺼집니다.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "반복을 종료한 집안일이 있다면 반복 종료를 지원하는 버전에서 복원하세요.",
                            color = palette.muted, style = MaterialTheme.typography.bodyMedium
                        )
                        HomeCrewSecondaryButton(
                            text = "백업 파일 선택",
                            enabled = !busy,
                            onClick = { importLauncher.launch(arrayOf("application/json", "text/plain")) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (!exporting) {
                            val result = restore.message
                            if (result != null) BackupNotice(result, restore.failed)
                            else message?.let { BackupNotice(it, failed) }
                        }
                    }
                }
            }
            item {
                Text(
                    "앱이나 앱 데이터를 삭제하면 이 기기에 저장된 정보가 사라질 수 있습니다.",
                    color = palette.muted, style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }

    if (pendingRestore != null) {
        AlertDialog(
            onDismissRequest = { pendingRestore = null },
            title = { Text("기존 집안일을 교체할까요?") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space12)
                ) {
                    Text("현재 모든 집안일과 완료·건너뛰기 기록을 백업 데이터로 교체합니다. 먼저 필요한 기록을 백업해 주세요.")
                    Text("집안일별 알림은 꺼집니다. 복원 후 상세 화면에서 다시 켤 수 있습니다.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val data = pendingRestore ?: return@TextButton
                    pendingRestore = null
                    restore.start(viewModel, context, data)
                }) { Text("기록 교체", color = palette.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingRestore = null }) { Text("취소") }
            }
        )
    }
}
