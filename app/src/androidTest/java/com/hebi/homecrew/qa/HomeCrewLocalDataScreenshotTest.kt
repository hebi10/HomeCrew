package com.hebi.homecrew.qa

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.hebi.homecrew.MainActivity
import com.hebi.homecrew.data.local.HomeCrewDatabase
import com.hebi.homecrew.data.local.HomeCrewRoomRepository
import com.hebi.homecrew.ui.setup.LocalHouseholdStore
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeCrewLocalDataScreenshotTest {
    private val device: UiDevice
        get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    @Test
    fun localBackupScreenCanBeOpenedWithoutChangingData() {
        var activity = ActivityScenario.launch(MainActivity::class.java)
        try {
            verifyLocalBackupScreen {
                activity.close()
                activity = ActivityScenario.launch(MainActivity::class.java)
            }
        } finally {
            activity.close()
        }
    }

    private fun verifyLocalBackupScreen(restart: () -> Unit) {
        device.dismissEmulatorLauncherAnrIfShown()
        device.waitForIdle()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val launchMode = InstrumentationRegistry.getArguments().getString("firstInstallMode")
            ?.takeIf { it.isNotBlank() }
        val repository = HomeCrewRoomRepository(HomeCrewDatabase.get(context).chores())
        val directory = InstrumentationRegistry.getArguments()
            .getString("additionalTestOutputDir")?.takeIf(String::isNotBlank)
            ?.let(::File) ?: requireNotNull(context.externalMediaDirs.firstOrNull())
        val output = File(directory, "screen-qa").also { assertTrue(it.exists() || it.mkdirs()) }
        val freshSetup = device.wait(
            Until.hasObject(By.text("집·구성원 설정")), if (launchMode == null) 2_000 else 15_000
        )
        if (launchMode != null) assertTrue("설치 직후 시작 화면을 표시해야 합니다.", freshSetup)
        if (freshSetup) {
            assertTrue(device.hasObject(By.text("백업에서 시작")))
            assertTrue(device.takeScreenshot(File(output, "00-setup-intro.png")))
            if (launchMode == "solo") {
                tap("혼자 바로 시작")
            } else {
                tap("집·구성원 설정")
                capture("우리 집 만들기", "00-setup-household", output)
                tap("다음")
                capture("함께할 사람 등록", "00-setup-members", output)
                tap("다음")
                capture("집안일을 선택하세요", "00-setup-templates", output)
                tap("건너뛰고 홈 보기")
            }
            requireNotNull(device.wait(Until.findObject(By.text("첫 집안일 추가")), 12_000))
            assertTrue(device.takeScreenshot(File(output, "00-first-home-empty.png")))
            val setup = requireNotNull(LocalHouseholdStore(context).load())
            assertEquals(emptyList<String>(), setup.selectedTemplateIds)
            val snapshot = runBlocking { repository.snapshot() }
            assertTrue(snapshot.definitions.isEmpty() && snapshot.chores.isEmpty())
            if (launchMode != null) addAndCompleteFirstChore(repository, output, restart)
        }
        requireNotNull(device.wait(Until.findObject(By.desc("집안일 탭")), 12_000)).click()
        requireNotNull(device.wait(Until.findObject(By.desc("화면 제목: 집안일")), 12_000))
        val beforeBackup = runBlocking { repository.snapshot() }
        var button = device.wait(Until.findObject(By.text("데이터 백업·복원")), 2_000)
        repeat(10) {
            if (button == null) {
                device.swipe(device.displayWidth / 2, device.displayHeight * 4 / 5,
                    device.displayWidth / 2, device.displayHeight / 3, 20)
                button = device.wait(Until.findObject(By.text("데이터 백업·복원")), 1_000)
            }
        }
        requireNotNull(button) { "데이터 관리 진입 버튼이 없습니다." }.click()
        requireNotNull(device.wait(Until.findObject(By.desc("화면 제목: 로컬 데이터 관리")), 12_000))
        assertTrue(device.takeScreenshot(File(output, "13-local-backup-restore.png")))
        requireNotNull(device.wait(Until.findObject(By.desc("뒤로")), 4_000)).click()
        requireNotNull(device.wait(Until.findObject(By.desc("집안일 탭")), 12_000)) {
            "데이터 관리에서 목록으로 복귀하지 못했습니다."
        }
        requireNotNull(device.wait(Until.findObject(By.text("데이터 백업·복원")), 12_000)) {
            "데이터 관리에서 돌아오면 목록의 이전 스크롤 위치를 유지해야 합니다."
        }
        assertEquals(beforeBackup, runBlocking { repository.snapshot() })
    }

    private fun tap(text: String) {
        // A Compose button can expose its label on the merged accessibility node.
        val button = device.findObject(By.desc(text))
            ?: device.wait(Until.findObject(By.text(text)), 5_000)
            ?: device.wait(Until.findObject(By.desc(text)), 5_000)
        requireNotNull(button) { "버튼을 찾을 수 없습니다: $text" }.click()
        device.waitForIdle()
    }

    private fun capture(title: String, filename: String, output: File) {
        requireNotNull(device.wait(Until.findObject(By.desc("화면 제목: $title")), 10_000)) { title }
        device.waitForIdle()
        assertTrue(device.takeScreenshot(File(output, "$filename.png")))
    }

    private fun addAndCompleteFirstChore(
        repository: HomeCrewRoomRepository,
        output: File,
        restart: () -> Unit
    ) {
        val name = "First chore QA"
        tap("첫 집안일 추가")
        val input = requireNotNull(device.wait(Until.findObject(By.clazz("android.widget.EditText")), 12_000))
        input.text = name
        tap("집안일 저장")
        requireNotNull(device.wait(Until.findObject(By.desc("화면 제목: $name")), 12_000))
        device.pressBack()
        val completion = By.desc("$name · 완료 처리")
        requireNotNull(device.wait(Until.findObject(completion), 12_000)).click()
        requireNotNull(device.wait(Until.findObject(By.desc("$name · 완료 취소")), 12_000))
        restart()
        requireNotNull(device.wait(Until.findObject(By.desc("$name · 완료 취소")), 15_000))
        val saved = runBlocking { repository.snapshot() }
        assertEquals(listOf(name), saved.definitions.map { it.name })
        assertEquals("나", saved.chores.single().completedBy)
        assertTrue(device.takeScreenshot(File(output, "00-first-home-completed.png")))
    }
}
