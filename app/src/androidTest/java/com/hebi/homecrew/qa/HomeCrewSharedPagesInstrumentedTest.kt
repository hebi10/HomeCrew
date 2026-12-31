package com.hebi.homecrew.qa

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.core.content.IntentCompat
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.hebi.homecrew.MainActivity
import com.hebi.homecrew.data.auth.HomeCrewAuthSession
import com.hebi.homecrew.data.auth.HomeCrewAuthUser
import com.hebi.homecrew.data.cloud.*
import com.hebi.homecrew.ui.screens.HomeCrewAccountContent
import com.hebi.homecrew.ui.screens.HomeCrewSharedHouseholdsDialog
import com.hebi.homecrew.ui.screens.homeCrewAccountUiState
import com.hebi.homecrew.ui.theme.HomeCrewTheme
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import com.hebi.homecrew.data.cloud.friendInviteCode
import com.hebi.homecrew.data.cloud.friendInviteText
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeCrewSharedPagesInstrumentedTest {
    private val compose = createEmptyComposeRule()
    private val activityRule = ActivityScenarioRule(MainActivity::class.java)
    @get:Rule val rules: RuleChain = RuleChain.outerRule(compose).around(activityRule)
    private val device get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private class FakeGateway : HomeCrewSharedHouseholdGateway {
        private val homes = CopyOnWriteArrayList(listOf(
            SharedHouseholdSummary("house-owner", "QA 소유 공간", 2, true),
            SharedHouseholdSummary("house-member", "QA 참여 공간", 2, false)
        ))
        val calls = CopyOnWriteArrayList<String>()
        override suspend fun list() = homes.toList()
        override suspend fun create(request: SharedHouseholdCreateRequest): String {
            check(request.displayName == "주인")
            calls.add("create:${request.name}")
            homes.add(SharedHouseholdSummary("house-created", request.name, 1, true))
            return "house-created"
        }
        override suspend fun invite(householdId: String): HomeCrewCloudInvite {
            check(householdId == "house-owner")
            calls.add("invite:$householdId")
            return HomeCrewCloudInvite("0123456789ABCDEF", householdId, System.currentTimeMillis() + 3_600_000L)
        }
        private var pending: SharedInviteTicket? = null
        override suspend fun previewInvite(code: String): SharedInvitePreview {
            check(code == "FEDCBA9876543210")
            calls.add("preview")
            return SharedInvitePreview("QA 새 참여 공간", System.currentTimeMillis() + 3_600_000L)
        }
        override suspend fun requestJoin(code: String, displayName: String, expectedName: String) {
            check(code == "FEDCBA9876543210" && expectedName == "QA 새 참여 공간")
            check(displayName == "동거인")
            calls.add("request")
            pending = SharedInviteTicket(java.util.UUID.randomUUID().toString(), expectedName, displayName,
                System.currentTimeMillis() + 3_600_000L, SharedInviteStatus.PENDING)
        }
        override suspend fun invitations(householdId: String?): List<SharedInviteTicket> =
            if (householdId == null) listOfNotNull(pending) else emptyList()

        fun approveAsOwner() {
            check(pending != null)
            homes.add(SharedHouseholdSummary("house-joined", "QA 새 참여 공간", 2, false))
            pending = null
        }
        override fun choreGateway(): RemoteHouseholdChoreGateway = error("Unexpected chore gateway")
        override fun completionJournal(householdId: String): HomeCrewCompletionJournal = error("Unexpected journal")
        override fun migrationJournal(householdId: String): HomeCrewLocalMigrationJournal = error("Unexpected journal")
        override suspend fun deletionPreflight(): AccountDeletionPreflight = error("Unexpected deletion")
        override suspend fun roster(householdId: String): SharedHouseholdRoster = error("Unexpected roster")
        override suspend fun renameMember(householdId: String, memberUid: String, displayName: String, expectedRosterDigest: String) {
            error("Unexpected rename")
        }
        override suspend fun changeMembership(householdId: String, memberUid: String, action: SharedMembershipAction, expectedRosterDigest: String) {
            error("Unexpected membership change")
        }
    }

    private fun find(label: String, scroll: Boolean = false): SemanticsNodeInteraction {
        val matcher = hasText(label) or hasContentDescription(label)
        try {
            compose.waitUntil(timeoutMillis = 15_000) {
                compose.onAllNodes(matcher).fetchSemanticsNodes().size == 1
            }
            val node = compose.onNode(matcher)
            if (scroll && !node.isDisplayed()) node.performScrollTo()
            return node.assertIsDisplayed()
        } catch (failure: Throwable) {
            runCatching {
                val directory = evidenceDirectory()
                device.takeScreenshot(File(directory, "error-shared-pages.png"))
                device.dumpWindowHierarchy(File(directory, "hierarchy-shared-pages.xml"))
            }
            throw AssertionError("Expected visible Compose control: $label", failure)
        }
    }
    private fun tap(label: String, scroll: Boolean = false) {
        find(label, scroll).assertIsEnabled().performClick()
        compose.waitForIdle()
    }
    private fun input(value: String) {
        compose.onNode(hasSetTextAction()).performScrollTo().performTextReplacement(value)
    }
    private fun evidenceDirectory(): File {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
            ?.takeIf { it.isNotBlank() }?.let(::File)
            ?: requireNotNull(instrumentation.targetContext.externalMediaDirs.firstOrNull())
        val directory = File(output, "screen-qa-fake-gateway")
        assertTrue(directory.isDirectory || directory.mkdirs())
        return directory
    }
    private fun capture(name: String) {
        compose.waitForIdle()
        device.waitForIdle()
        assertTrue(device.takeScreenshot(File(evidenceDirectory(), "$name.png")))
    }

    @Test
    fun familyEntryIsAvailableOnlyWithSharedAccess() {
        var sharedAccess by mutableStateOf(false)
        var opened = false
        val signedIn = HomeCrewAuthSession.SignedIn(HomeCrewAuthUser("qa-owner", "QA 소유자", null))
        var session by mutableStateOf<HomeCrewAuthSession>(signedIn)
        activityRule.scenario.onActivity { activity ->
            activity.setContent {
                HomeCrewTheme(darkTheme = false) {
                    HomeCrewAccountContent(
                        uiState = homeCrewAccountUiState(session, false, null),
                        onSignIn = {},
                        onOpenSharedHouseholds = if (sharedAccess) ({ opened = true }) else null
                    )
                }
            }
        }

        val familyEntry = compose.onNodeWithText("친구·가족과 함께하기")
        familyEntry.assertDoesNotExist()
        compose.runOnIdle { sharedAccess = true }
        familyEntry.performClick()
        compose.runOnIdle { assertTrue(opened) }
        compose.runOnIdle { session = HomeCrewAuthSession.LocalOnly }
        familyEntry.assertDoesNotExist()
    }

    @Test
    fun sharedSpaceNavigationAndOwnerGate() {
        val gateway = FakeGateway()
        val opened = CopyOnWriteArrayList<String>()
        var useWorkspace by mutableStateOf(false)
        val selectHousehold: (SharedHouseholdSummary) -> Unit = { opened.add(it.id) }
        activityRule.scenario.onActivity { activity ->
            activity.setContent {
                HomeCrewTheme(darkTheme = false) {
                    HomeCrewSharedHouseholdsDialog(
                        gateway, "qa-owner",
                        onSelectHousehold = if (useWorkspace) selectHousehold else null
                    ) {}
                }
            }
        }
        device.dismissEmulatorLauncherAnrIfShown()
        find("공동 공간 관리")
        find("QA 소유 공간")
        capture("P17-shared-list-fake")
        compose.onNodeWithText("공동 공간 이름").assertDoesNotExist()
        tap("공동 공간: QA 참여 공간")
        find("공동 공간 설정")
        find("구성원 관리", scroll = true)
        compose.onNodeWithText("친구·가족 초대").assertDoesNotExist()
        compose.onNodeWithText("대용량 이전 관리").assertDoesNotExist()
        tap("뒤로")
        tap("공동 공간: QA 소유 공간")
        find("친구·가족 초대", scroll = true)
        find("대용량 이전 관리", scroll = true)
        capture("P20-owner-settings-fake")
        tap("친구·가족 초대", scroll = true)
        find("공동 공간 초대·참여")
        compose.onNodeWithText("초대 코드 공유").assertDoesNotExist()
        tap("초대 코드 발급")
        find("0123456789ABCDEF", scroll = true)
        capture("P18-invite-fake")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val chooserIntent = AtomicReference<Intent>()
        val shareMonitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_CHOOSER) return null
                chooserIntent.set(intent)
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(shareMonitor)
        try {
            tap("초대 코드 공유", scroll = true)
            val shareIntent = IntentCompat.getParcelableExtra(
                requireNotNull(chooserIntent.get()), Intent.EXTRA_INTENT, Intent::class.java
            )
            assertNotNull(shareIntent)
            assertEquals(Intent.ACTION_SEND, shareIntent?.action)
            assertEquals("text/plain", shareIntent?.type)
            val message = requireNotNull(shareIntent?.getStringExtra(Intent.EXTRA_TEXT))
            assertEquals(friendInviteText("0123456789ABCDEF"), message)
            assertEquals("0123456789ABCDEF", friendInviteCode(message))
        } finally {
            instrumentation.removeMonitor(shareMonitor)
        }
        assertEquals(listOf("invite:house-owner"), gateway.calls.toList())
        tap("뒤로")
        find("공동 공간 설정")
        tap("뒤로")
        find("공동 공간 관리")
        compose.onNodeWithText("0123456789ABCDEF").assertDoesNotExist()
        tap("공동 공간 만들기", scroll = true)
        find("새 공동 공간")
        compose.onNodeWithText("QA 소유 공간").assertDoesNotExist()
        compose.onAllNodes(hasSetTextAction())[0].performScrollTo().performTextReplacement("QA 생성 공간")
        compose.onAllNodes(hasSetTextAction())[1].performScrollTo().performTextReplacement("주인")
        tap("공동 공간 만들기", scroll = true)
        find("QA 생성 공간", scroll = true)
        find("친구·가족 초대", scroll = true)
        tap("뒤로")
        // The standalone owner panel includes migration. Only workspace entry accepts a selection callback.
        compose.runOnIdle { useWorkspace = true }
        tap("초대 코드로 참여하기", scroll = true)
        find("공동 공간 초대·참여")
        compose.onNodeWithText("초대 코드 발급").assertDoesNotExist()
        input(friendInviteText("FEDCBA9876543210"))
        tap("공동 공간 확인", scroll = true)
        find("QA 새 참여 공간", scroll = true)
        compose.onNodeWithText("공동 집안일 보기").assertDoesNotExist()
        input("동거인")
        tap("참여 요청 보내기", scroll = true)
        find("승인 대기 중", scroll = true)
        find("요청 취소", scroll = true)
        compose.onNodeWithText("공동 집안일 보기").assertDoesNotExist()
        compose.onNode(hasContentDescription("QA 새 참여 공간 공동 공간 열기")).assertDoesNotExist()
        tap("승인 결과 다시 확인", scroll = true)
        find("승인 대기 중", scroll = true)
        activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        activityRule.scenario.onActivity { gateway.approveAsOwner() }
        activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        find("QA 새 참여 공간 공동 공간 열기", scroll = true)
        compose.onNodeWithText("승인 대기 중").assertDoesNotExist()
        assertTrue(opened.isEmpty())
        tap("새로고침", scroll = true)
        tap("공동 공간: QA 새 참여 공간", scroll = true)
        find("공동 집안일 보기", scroll = true)
        compose.onNodeWithText("친구·가족 초대").assertDoesNotExist()
        tap("뒤로")
        tap("QA 새 참여 공간 공동 공간 열기", scroll = true)
        assertEquals(listOf("house-joined"), opened.toList())
        assertEquals(listOf("invite:house-owner", "create:QA 생성 공간", "preview", "request"), gateway.calls.toList())
    }
}
