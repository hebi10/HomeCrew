package com.hebi.homecrew.qa

import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.hebi.homecrew.MainActivity
import com.hebi.homecrew.ui.screens.koreanDateLabel
import java.time.DayOfWeek
import java.time.LocalDate
import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainScreensScreenshotTest {
    @get:Rule
    val activityRule = ActivityScenarioRule(MainActivity::class.java)

    private val device: UiDevice
        get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private fun qaDirectory(): File {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val outputDir = InstrumentationRegistry.getArguments()
            .getString("additionalTestOutputDir")
            ?.takeIf { it.isNotBlank() }
            ?.let(::File)
            ?: requireNotNull(context.externalMediaDirs.firstOrNull())
        return File(outputDir, "screen-qa").also {
            assertTrue(it.isDirectory || it.mkdirs())
        }
    }

    private fun dumpFailedUi(label: String) {
        val safeLabel = label.replace(Regex("[^A-Za-z0-9가-힣]"), "_")
        device.takeScreenshot(File(qaDirectory(), "error-${safeLabel}.png"))
        device.dumpWindowHierarchy(File(qaDirectory(), "hierarchy-${safeLabel}.xml"))
    }

    private fun tapTab(label: String) {
        val tab = device.wait(Until.findObject(By.desc("${label} 탭")), 8_000)
            ?: device.wait(Until.findObject(By.text(label)), 2_000)
        if (tab == null) dumpFailedUi(label)
        requireNotNull(tab) { "하단 탐색 탭을 찾을 수 없음: $label" }.click()
        device.waitForIdle()
    }

    private fun tapButton(label: String) {
        val button = device.wait(Until.findObject(By.text(label)), 5_000)
            ?: device.wait(Until.findObject(By.desc(label)), 5_000)
        if (button == null) dumpFailedUi(label)
        requireNotNull(button) { "버튼을 찾을 수 없음: $label" }.click()
        device.waitForIdle()
    }

    private fun calendarPeriodSelector(label: String): androidx.test.uiautomator.BySelector {
        val pattern = when (label) {
            "월" -> """^\d{4}년 \d{1,2}월$"""
            "주" -> """^\d{1,2}/\d{1,2} – \d{1,2}/\d{1,2}$"""
            "일" -> """^\d{1,2}월 \d{1,2}일 \([월화수목금토일]\)$"""
            else -> error("지원하지 않는 일정 표시 방식: $label")
        }
        return By.res("homecrew_schedule_period").text(java.util.regex.Pattern.compile(pattern))
    }

    private fun tapCalendarMode(label: String) {
        val period = calendarPeriodSelector(label)
        if (device.findObject(period) == null) {
            val option = device.wait(Until.findObject(By.desc("$label 보기")), 8_000)
            if (option == null) dumpFailedUi("$label 보기 버튼")
            val bounds = requireNotNull(option) { "일정 표시 방식 버튼을 찾지 못했습니다: $label" }.visibleBounds
            assertTrue("일정 표시 방식 버튼을 누르지 못했습니다: $label",
                device.click(bounds.centerX(), bounds.centerY()))
        }
        val renderedPeriod = device.wait(Until.findObject(period), 12_000)
        if (renderedPeriod == null) dumpFailedUi("$label 보기 실제 기간")
        requireNotNull(renderedPeriod) { "일정 표시 기간이 $label 상태로 전환되지 않았습니다." }
        device.waitForIdle()
    }

    private fun verifySundaySelection(month: Boolean) {
        val today = LocalDate.now()
        val sunday = (if (month) today.withDayOfMonth(1) else today).with(DayOfWeek.SUNDAY)
        val date = koreanDateLabel(sunday)
        val cell = device.wait(Until.findObject(By.descStartsWith("$date,")), 5_000)
        if (cell == null) dumpFailedUi("일요일 표시")
        val rect = requireNotNull(cell) { "일요일이 보이지 않습니다: $date" }.visibleBounds
        val density = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        assertTrue("일요일 터치 영역이 잘렸습니다: $rect",
            rect.width() + 1 >= (48 * density).toInt() && rect.height() + 1 >= (48 * density).toInt())
        assertTrue("일요일을 선택할 수 없습니다.", device.click(rect.centerX(), rect.centerY()))
        device.waitForIdle()
        tapCalendarMode("일")
        requireNotNull(device.wait(Until.findObject(By.res("homecrew_schedule_period").text(date)), 5_000)) {
            "일요일 선택 결과가 일 보기에 반영되지 않았습니다: $date"
        }
        tapButton("오늘")
        awaitText(koreanDateLabel(today))
    }

    private fun openSettingsMenu(label: String, title: String) {
        val selector = By.desc("설정 메뉴: $label")
        var row = device.wait(Until.findObject(selector), 800)
        repeat(10) {
            if (row == null) {
                device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4,
                    device.displayWidth / 2, device.displayHeight / 3, 18)
                device.waitForIdle()
                row = device.wait(Until.findObject(selector), 800)
            }
        }
        if (row == null) dumpFailedUi(label)
        val bounds = requireNotNull(row) { "설정 메뉴 없음: $label" }.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        awaitScreenTitle(title)
    }

    private fun backToSettingsHub() {
        device.pressBack()
        awaitScreenTitle("설정")
    }

    private fun awaitText(label: String) {
        val node = device.wait(Until.findObject(By.text(label)), 12_000)
        if (node == null) dumpFailedUi(label)
        requireNotNull(node) { "화면에서 텍스트가 표시되지 않음: $label" }
        device.waitForIdle()
    }

    private fun awaitScreenTitle(title: String) {
        var node = device.wait(Until.findObject(By.desc("화면 제목: $title")), 12_000)
        if (node == null && device.dismissEmulatorLauncherAnrIfShown()) {
            node = device.wait(Until.findObject(By.desc("화면 제목: $title")), 8_000)
        }
        if (node == null) dumpFailedUi(title)
        requireNotNull(node) { "화면 전환이 완료되지 않음: $title" }
        device.waitForIdle()
    }

    private fun assertWeeklyChartFitsAboveActions() {
        val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
        val density = resources.displayMetrics.density
        // Larger fonts use a scrollable layout. Check the complete axis on a regular phone.
        if (resources.configuration.fontScale > 1f || device.displayHeight / density < 800f ||
            device.displayWidth / density < 360f) return
        device.waitForIdle()
        val boundary = (device.findObject(By.text("실행 취소"))
            ?: requireNotNull(device.findObject(By.desc("통계 탭")))).visibleBounds.top
        val columns = device.findObjects(By.desc(java.util.regex.Pattern.compile("[월화수목금토일]요일 완료 [0-9]+건")))
        assertTrue("요일별 완료 통계 7개가 모두 보여야 합니다.", columns.size == 7)
        // The bar (64dp) and both 20sp text lines must be inside the scroll viewport.
        for (column in columns) {
            val bounds = column.visibleBounds
            assertTrue(
                "통계의 요일 또는 건수가 가려졌습니다: $bounds, 하단 동작 위치 $boundary",
                bounds.bottom <= boundary && bounds.height() / density >= 104f
            )
        }
    }

    private fun screenshot(name: String) {
        val directory = qaDirectory()
        device.waitForIdle()
        Thread.sleep(250)
        assertTrue("화면 캡처 실패: $name", device.takeScreenshot(File(directory, "$name.png")))
    }

    private fun selectSetupTemplate(name: String) {
        val selector = By.text(name)
        for (direction in listOf(Direction.DOWN, Direction.UP)) {
            repeat(12) {
                val option = device.findObject(selector)
                if (option != null) {
                    option.click()
                    device.waitForIdle()
                    return
                }
                val list = requireNotNull(device.findObject(By.scrollable(true))) {
                    "집안일 템플릿 목록을 찾을 수 없습니다."
                }
                list.scroll(direction, 0.25f)
                device.waitForIdle()
            }
        }
        dumpFailedUi(name)
        error("QA에서 사용할 집안일 템플릿을 찾을 수 없습니다: $name")
    }

    private fun completeSetupIfShown() {
        device.dismissEmulatorLauncherAnrIfShown()
        val start = device.wait(Until.findObject(By.text("집·구성원 설정")), 3_000)
        if (start == null) return
        assertNull("과거 시연 안내가 표시되면 안 됩니다.", device.findObject(By.textContains("현재 시연용")))
        screenshot("00-setup-intro")
        start.click()
        awaitScreenTitle("우리 집 만들기")
        screenshot("00-setup-household")
        tapButton("다음")
        awaitScreenTitle("함께할 사람 등록")
        if (InstrumentationRegistry.getArguments().getString("captureDesignTabs") == "true") {
            val input = device.wait(Until.findObject(By.clazz("android.widget.EditText")), 8_000)
            requireNotNull(input) { "디자인 QA 구성원 입력란이 없습니다." }.text = "Jimin"
            tapButton("+ 구성원 추가")
            awaitText("Jimin")
        }
        screenshot("00-setup-members")
        tapButton("다음")
        awaitScreenTitle("집안일을 선택하세요")
        assertNull("템플릿의 오래된 시연 문구를 제거해야 합니다.", device.findObject(By.textContains("시연 데이터")))
        requireNotNull(device.wait(Until.findObject(By.textStartsWith("0개 선택")), 8_000)) {
            "새 설정에서는 집안일이 미리 선택되면 안 됩니다."
        }
        screenshot("00-setup-templates")
        listOf("설거지", "욕실 청소", "빨래 정리", "분리수거").forEach(::selectSetupTemplate)
        tapButton("선택한 집안일로 시작")
        awaitScreenTitle("우리 집")
    }

    @Test
    fun captureMainTabsAndBasicInteractions() {
        device.waitForIdle()
        completeSetupIfShown()
        awaitScreenTitle("우리 집")
        assertNull("개발용 갤러리는 사용자 홈에 표시하면 안 됩니다.", device.findObject(By.desc("1-A 디자인 시스템 보기")))
        assertNull("홈에 중복 저장 안내를 표시하면 안 됩니다.", device.findObject(By.textContains("다른 기기와 동기화되지 않습니다")))
        awaitText("보는 구성원 · 나")
        awaitText("우리 집 오늘의 진행률")
        awaitText("집안일 추가")
        // A preceding detail test can stop after completing the shared demo task.
        // Prepare the fixture independently and still verify the counter increment below.
        if (!device.hasObject(By.desc("설거지 · 완료 처리")) &&
            device.hasObject(By.desc("설거지 · 완료 취소"))
        ) {
            tapButton("설거지 · 완료 취소")
            requireNotNull(device.wait(Until.findObject(By.desc("설거지 · 완료 처리")), 8_000))
            device.wait(Until.gone(By.text("설거지 · 완료 기록 취소")), 6_000)
        }
        screenshot("01-home-light")

        tapTab("일정")
        awaitScreenTitle("일정")
        awaitText("구성원별 일정")
        tapCalendarMode("주")
        screenshot("02-schedule-light")
        verifySundaySelection(month = false)

        tapCalendarMode("월")
        screenshot("02-schedule-month-light")
        verifySundaySelection(month = true)
        tapCalendarMode("일")
        screenshot("02-schedule-day-light")
        tapButton("다음 기간")
        screenshot("02-schedule-next-day")
        tapButton("선택 날짜에 집안일 추가")
        awaitScreenTitle("집안일 추가")

        val selectedDate = java.time.LocalDate.now().plusDays(1)
        val startDateLabel = "시작일: ${selectedDate}"
        var prefilledDate = device.wait(Until.findObject(By.text(startDateLabel)), 1_000)
        repeat(6) {
            if (prefilledDate == null) {
                device.swipe(
                    device.displayWidth / 2,
                    device.displayHeight * 3 / 4,
                    device.displayWidth / 2,
                    device.displayHeight / 3,
                    18
                )
                device.waitForIdle()
                prefilledDate = device.wait(Until.findObject(By.text(startDateLabel)), 1_000)
            }
        }
        assertNotNull("선택 날짜를 새 집안일의 시작일로 반영해야 합니다.", prefilledDate)
        screenshot("02-schedule-date-prefilled-add")
        device.pressBack()
        awaitScreenTitle("일정")
        tapButton("오늘")
        tapCalendarMode("주")

        tapTab("집안일")
        awaitScreenTitle("집안일")
        awaitText("등록된 집안일")
        awaitText("필터 및 정렬")
        screenshot("03-chores-light")
        tapButton("필터 및 정렬")
        awaitText("카테고리")
        screenshot("03-chores-filters-expanded")
        tapButton("주방")
        val apply = By.text(java.util.regex.Pattern.compile("결과 [0-9]+건 보기"))
        requireNotNull(device.wait(Until.findObject(apply), 5_000)).click()
        val removeKitchen = By.desc("카테고리 주방 해제")
        requireNotNull(device.wait(Until.findObject(removeKitchen), 5_000))
        tapButton("필터 및 정렬")
        tapButton("상세 조건 초기화")
        device.pressBack()
        assertTrue("상세 조건이 닫히지 않았습니다.", device.wait(Until.gone(By.desc("필터 닫기")), 5_000))
        assertTrue("취소한 조건이 적용됐습니다.", device.wait(Until.hasObject(removeKitchen), 5_000))
        requireNotNull(device.findObject(removeKitchen)).click()
        assertTrue(device.wait(Until.gone(removeKitchen), 5_000))
        tapButton("완료")
        awaitText("모두 지우기")
        screenshot("03-chores-status-filter")
        tapButton("모두 지우기")
        awaitText("등록된 집안일")

        tapTab("통계")
        awaitScreenTitle("통계")
        screenshot("04-stats-light")

        tapTab("홈")
        awaitScreenTitle("우리 집")
        val complete = device.wait(Until.findObject(By.descEndsWith(" · 완료 처리")), 10_000)
        if (complete == null) dumpFailedUi("완료 처리")
        val counterSelector = By.text(java.util.regex.Pattern.compile("^\\d+ / \\d+$"))
        val countText = requireNotNull(device.wait(Until.findObject(counterSelector), 8_000)) {
            "오늘의 완료 수치를 확인할 수 없습니다."
        }.text
        val (before, total) = countText.split(" / ").map { it.toInt() }
        require(before < total) { "완료 처리할 예정 회차가 없습니다." }
        requireNotNull(complete) { "완료 버튼을 찾을 수 없음" }.click()
        awaitScreenTitle("우리 집")
        awaitText("${before + 1} / $total")
        screenshot("05-home-after-completion")
        if (InstrumentationRegistry.getArguments().getString("captureDesignTabs") == "true") {
            var overview = device.wait(Until.findObject(By.text("전체 현황")), 800)
            repeat(8) {
                if (overview == null) {
                    device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4,
                        device.displayWidth / 2, device.displayHeight / 3, 18)
                    device.waitForIdle()
                    overview = device.wait(Until.findObject(By.text("전체 현황")), 800)
                }
            }
            requireNotNull(overview) { "구성원별 전체 현황이 표시되지 않습니다." }
            screenshot("05-home-member-overview")
            // Tabs restore their own scroll positions. Leave the title visible for the theme checks.
            val title = By.desc("화면 제목: 우리 집")
            repeat(8) {
                if (!device.hasObject(title)) {
                    device.swipe(device.displayWidth / 2, device.displayHeight / 3,
                        device.displayWidth / 2, device.displayHeight * 3 / 4, 18)
                    device.waitForIdle()
                }
            }
            assertTrue("홈 상단으로 돌아오지 못했습니다.", device.hasObject(title))
        }

        tapTab("통계")
        awaitScreenTitle("통계")
        awaitText("완료율")
        assertWeeklyChartFitsAboveActions()
        screenshot("06-stats-after-completion")

        tapTab("홈")
        awaitScreenTitle("우리 집")
        val themeOrder = listOf("시스템", "라이트", "다크")
        repeat(themeOrder.size) {
            if (device.wait(Until.findObject(By.desc("테마 전환 · 현재 다크")), 700) == null) {
                val currentMode = themeOrder.firstOrNull { mode ->
                    device.findObject(By.desc("테마 전환 · 현재 $mode")) != null
                }
                if (currentMode == null) dumpFailedUi("테마 현재 상태")
                requireNotNull(currentMode) { "현재 테마를 확인하지 못했습니다." }

                val nextMode = themeOrder[(themeOrder.indexOf(currentMode) + 1) % themeOrder.size]
                val button = device.wait(
                    Until.findObject(By.desc("테마 전환 · 현재 $currentMode")), 5_000
                )
                if (button == null) dumpFailedUi("테마 전환 버튼")
                requireNotNull(button) { "테마 전환 버튼을 찾을 수 없습니다." }.click()

                val updated = device.wait(
                    Until.findObject(By.desc("테마 전환 · 현재 $nextMode")), 10_000
                )
                if (updated == null) dumpFailedUi("테마 전환 상태")
                requireNotNull(updated) { "테마가 $nextMode 상태로 전환되지 않았습니다." }
                device.waitForIdle()
            }
        }
        val dark = device.wait(
            Until.findObject(By.desc("테마 전환 · 현재 다크")), 5_000
        )
        if (dark == null) dumpFailedUi("다크 모드")
        requireNotNull(dark) { "다크 모드 적용을 확인하지 못했습니다." }
        Thread.sleep(900)
        screenshot("07-home-dark")
        if (InstrumentationRegistry.getArguments().getString("captureDarkTabs") != "false") {
            tapTab("일정")
            awaitScreenTitle("일정")
            tapCalendarMode("주")
            screenshot("02-schedule-dark")
            tapCalendarMode("월")
            screenshot("02-schedule-month-dark")
            tapCalendarMode("일")
            screenshot("02-schedule-day-dark")
            tapTab("집안일")
            awaitScreenTitle("집안일")
            screenshot("03-chores-dark")
            tapTab("통계")
            awaitScreenTitle("통계")
            screenshot("04-stats-dark")
            tapTab("홈")
            awaitScreenTitle("우리 집")
        }

        val settings = device.wait(Until.findObject(By.desc("집 및 앱 설정")), 10_000)
        if (settings == null) dumpFailedUi("집 및 앱 설정")
        requireNotNull(settings) { "설정 진입 버튼을 찾을 수 없습니다." }.click()
        awaitText("설정")
        Thread.sleep(900)
        screenshot("13-settings-dark")
        openSettingsMenu("화면 테마", "화면 테마")

        var lightOption = device.wait(Until.findObject(By.text("라이트")), 800)
        repeat(12) {
            if (lightOption == null) {
                device.swipe(
                    device.displayWidth / 2, device.displayHeight * 3 / 4,
                    device.displayWidth / 2, device.displayHeight / 3, 18
                )
                device.waitForIdle()
                lightOption = device.wait(Until.findObject(By.text("라이트")), 800)
            }
        }
        if (lightOption == null) dumpFailedUi("설정 라이트 테마")
        requireNotNull(lightOption) { "설정 화면에서 라이트 테마를 찾을 수 없습니다." }.click()
        device.waitForIdle()
        Thread.sleep(900)
        screenshot("13-settings-light-theme")
        backToSettingsHub()

        var settingsTitle = device.wait(Until.findObject(By.text("설정")), 700)
        repeat(12) {
            if (settingsTitle == null) {
                device.swipe(
                    device.displayWidth / 2, device.displayHeight / 3,
                    device.displayWidth / 2, device.displayHeight * 3 / 4, 18
                )
                device.waitForIdle()
                settingsTitle = device.wait(Until.findObject(By.text("설정")), 700)
            }
        }
        if (settingsTitle == null) dumpFailedUi("설정 라이트 상단")
        requireNotNull(settingsTitle) { "설정 화면 상단으로 복귀하지 못했습니다." }
        screenshot("13-settings-light")
        openSettingsMenu("알림 설정", "알림 설정")
        awaitText("오늘 할 일 알림")
        screenshot("P26-reminder-light")
        backToSettingsHub()
        openSettingsMenu("구성원 관리", "구성원 관리")
        screenshot("P15-local-members-light")
        backToSettingsHub()

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val oauthResource = context.resources.getIdentifier(
            "default_web_client_id", "string", context.packageName
        )
        if (InstrumentationRegistry.getArguments().getString("requireAccountQa") == "true") {
            assertTrue(
                "계정 회귀 테스트에 필요한 OAuth 리소스가 설치된 앱에 없습니다.",
                oauthResource != 0 && context.getString(oauthResource).isNotBlank()
            )
        }
        if (oauthResource != 0) {
            openSettingsMenu("계정", "계정 관리")

            // At large font scales the section header may be visible while its status is below the viewport.
            val settledStatus = By.text(java.util.regex.Pattern.compile("^(로그인 없이 사용 중|Google 계정 연결됨)$"))
            var accountStatus = device.wait(Until.findObject(settledStatus), 1_500)
            repeat(12) {
                if (accountStatus == null) {
                    if (device.findObject(By.text("계정 상태 확인 중")) != null) {
                        accountStatus = device.wait(Until.findObject(settledStatus), 8_000)
                    }
                    if (accountStatus == null) {
                        device.swipe(
                            device.displayWidth / 2, device.displayHeight * 3 / 4,
                            device.displayWidth / 2, device.displayHeight / 2, 18
                        )
                        device.waitForIdle()
                        accountStatus = device.wait(Until.findObject(settledStatus), 1_500)
                    }
                }
            }
            if (accountStatus == null) dumpFailedUi("계정 인증 상태")
            assertNotNull(
                "계정의 비로그인 또는 로그인 완료 상태가 표시되어야 합니다.",
                accountStatus
            )
            screenshot("14-account-section-light")

            var deletionLink = device.wait(
                Until.findObject(By.text("앱 외 계정 삭제 요청 안내")), 800
            )
            repeat(12) {
                if (deletionLink == null) {
                    device.swipe(
                        device.displayWidth / 2, device.displayHeight * 3 / 4,
                        device.displayWidth / 2, device.displayHeight / 3, 18
                    )
                    device.waitForIdle()
                    deletionLink = device.wait(
                        Until.findObject(By.text("앱 외 계정 삭제 요청 안내")), 800
                    )
                }
            }
            assertNotNull("앱 외 계정 삭제 안내 진입점이 보이지 않습니다.", deletionLink)
            backToSettingsHub()
            openSettingsMenu("개인정보처리방침", "개인정보")

            var privacyLink = device.wait(
                Until.findObject(By.text("개인정보처리방침")), 800
            )
            repeat(12) {
                if (privacyLink == null) {
                    device.swipe(
                        device.displayWidth / 2, device.displayHeight * 3 / 4,
                        device.displayWidth / 2, device.displayHeight / 3, 18
                    )
                    device.waitForIdle()
                    privacyLink = device.wait(
                        Until.findObject(By.text("개인정보처리방침")), 800
                    )
                }
            }
            assertNotNull("개인정보처리방침 진입점이 보이지 않습니다.", privacyLink)
        }
    }
}
