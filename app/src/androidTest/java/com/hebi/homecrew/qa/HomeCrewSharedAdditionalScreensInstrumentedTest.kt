package com.hebi.homecrew.qa

import androidx.activity.compose.setContent
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.hebi.homecrew.MainActivity
import com.hebi.homecrew.data.cloud.*
import com.hebi.homecrew.data.auth.GoogleSignIn
import com.hebi.homecrew.data.auth.SharedDeletionState
import com.hebi.homecrew.ui.screens.HomeCrewAccountDeletionReviewDialog
import com.hebi.homecrew.ui.screens.HomeCrewSharedChorePreviewDialog
import com.hebi.homecrew.ui.screens.HomeCrewSharedWorkspace
import com.hebi.homecrew.ui.theme.ThemeMode
import com.hebi.homecrew.ui.screens.HomeCrewSharedMemberManager
import com.hebi.homecrew.ui.screens.HomeCrewStagedMigrationManager
import com.hebi.homecrew.ui.screens.sharedChoreToday
import com.hebi.homecrew.ui.theme.HomeCrewTheme
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeCrewSharedAdditionalScreensInstrumentedTest {
    private val compose = createEmptyComposeRule()
    private val activityRule = ActivityScenarioRule(MainActivity::class.java)
    @get:Rule val rules: RuleChain = RuleChain.outerRule(compose).around(activityRule)
    private val device get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private enum class Page { OWNER, MEMBER, CHORES, STAGE, DELETION, BOARD }
    private val owner = RemoteHouseholdMember("qa-owner", true, "QA 소유자")
    private val member = RemoteHouseholdMember("qa-member", false, "QA 구성원")
    private val members = listOf(owner, member)
    private val house = "house-fixture-r14"

    private class ReadOnlyRemote(
        val snapshots: MutableStateFlow<RemoteSnapshot>,
        private val writes: AtomicInteger
    ) : RemoteHouseholdChoreGateway {
        private fun forbidden(): Nothing {
            writes.incrementAndGet()
            error("Fixture forbids writes")
        }
        override fun observe(householdId: String) = snapshots
        override suspend fun migrationStage(householdId: String) = RemoteMigrationStage(
            sessionId = "6dfdfbc0-3cc0-4db9-8cb3-1eb24cfc9c10", digest = "a".repeat(64),
            state = "PUBLISHING", nextIndex = 5, chunkCount = 5,
            receivedDefinitions = 20, definitionCount = 20,
            receivedOccurrences = 300, occurrenceCount = 300,
            publishIndex = 2, publishedDefinitions = 20, publishedOccurrences = 100
        )
        override suspend fun migrationReceipt(householdId: String, digest: String): RemoteMigrationReceipt? = null
        override suspend fun createChore(householdId: String, choreId: String, name: String, category: String,
            description: String, points: Int, assigneeUid: String): Long = forbidden()
        override suspend fun configureSchedule(householdId: String, choreId: String, expectedRevision: Long,
            schedule: RemoteSchedule): Long = forbidden()
        override suspend fun generateSchedule(householdId: String, choreId: String, expectedRevision: Long,
            fromEpochDay: Long, toEpochDay: Long): RemoteGenerationResult = forbidden()
        override suspend fun previewFutureSchedule(householdId: String, choreId: String,
            expectedRevision: Long): RemoteFutureSchedulePreview = error("Unexpected preview")
        override suspend fun applyFutureSchedule(householdId: String, choreId: String, expectedRevision: Long,
            previewDigest: String): RemoteFutureSchedulePreview = forbidden()
        override suspend fun importLocalManifest(manifest: LocalMigrationManifest): RemoteMigrationReceipt = forbidden()
        override suspend fun beginMigrationStage(upload: StagedMigrationUpload): RemoteMigrationStage = forbidden()
        override suspend fun appendMigrationChunk(householdId: String, sessionId: String,
            chunk: MigrationUploadChunk): RemoteMigrationStage = forbidden()
        override suspend fun sealMigrationStage(householdId: String, sessionId: String): RemoteMigrationStage = forbidden()
        override suspend fun publishMigrationChunk(householdId: String, stage: RemoteMigrationStage) { forbidden() }
        override suspend fun rollbackMigrationPublication(householdId: String, sessionId: String) { forbidden() }
        override suspend fun cancelMigrationStage(householdId: String, sessionId: String) { forbidden() }
        override suspend fun cleanupMigrationStage(householdId: String, sessionId: String) { forbidden() }
        override suspend fun recordCompletion(householdId: String, command: RemoteCompletionCommand): RemoteCompletionResult = forbidden()
    }

    private class ReadOnlyHouseholds(
        private val remote: ReadOnlyRemote,
        private val completion: HomeCrewCompletionJournal,
        private val migration: HomeCrewLocalMigrationJournal,
        private val members: List<RemoteHouseholdMember>,
        private val writes: AtomicInteger
    ) : HomeCrewSharedHouseholdGateway {
        @Volatile var preflightFails = false
        private fun forbidden(): Nothing {
            writes.incrementAndGet()
            error("Fixture forbids writes")
        }
        override fun choreGateway(): RemoteHouseholdChoreGateway = remote
        override fun completionJournal(householdId: String) = completion
        override fun migrationJournal(householdId: String) = migration
        override suspend fun roster(householdId: String) = SharedHouseholdRoster(members, "b".repeat(64), false)
        override suspend fun deletionPreflight(): AccountDeletionPreflight {
            check(!preflightFails)
            return AccountDeletionPreflight(
                listOf(AccountDeletionSpace("house-fixture-r14", "QA 우리 집", "OWNER"),
                    AccountDeletionSpace("house-other", "QA 참여 공간", "MEMBER")),
                ownerCount = 1, memberCount = 1, indexIssues = 1, lockedSpaces = 1,
                dataCategories = listOf("집안일", "완료 기록")
            )
        }
        override suspend fun list() = listOf(SharedHouseholdSummary("house-fixture-r14", "QA 우리 집", 2, true))
        override suspend fun create(request: SharedHouseholdCreateRequest): String = forbidden()
        override suspend fun invite(householdId: String): HomeCrewCloudInvite = forbidden()
        override suspend fun join(code: String): String = forbidden()
        override suspend fun renameMember(householdId: String, memberUid: String, displayName: String,
            expectedRosterDigest: String) { forbidden() }
        override suspend fun changeMembership(householdId: String, memberUid: String, action: SharedMembershipAction,
            expectedRosterDigest: String) { forbidden() }
    }

    private fun evidenceDirectory(): File {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
            ?.takeIf { it.isNotBlank() }?.let(::File)
            ?: requireNotNull(instrumentation.targetContext.externalMediaDirs.firstOrNull())
        return File(output, "screen-qa-fake-gateway").also { assertTrue(it.isDirectory || it.mkdirs()) }
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        device.waitForIdle()
        Thread.sleep(250)
        assertTrue(device.takeScreenshot(File(evidenceDirectory(), "$name.png")))
    }

    private fun dumpFailure(name: String) {
        runCatching {
            device.takeScreenshot(File(evidenceDirectory(), "error-$name.png"))
            device.dumpWindowHierarchy(File(evidenceDirectory(), "hierarchy-$name.xml"))
        }
    }

    private fun find(label: String, scroll: Boolean = false, substring: Boolean = false): SemanticsNodeInteraction {
        try {
            compose.waitUntil(timeoutMillis = 15_000) {
                compose.onAllNodes(hasText(label, substring = substring)).fetchSemanticsNodes().size == 1
            }
            val node = compose.onNodeWithText(label, substring = substring)
            if (scroll && !node.isDisplayed()) node.performScrollTo()
            return node.assertIsDisplayed()
        } catch (failure: Throwable) {
            dumpFailure("shared-additional")
            throw AssertionError("Expected visible Compose control: $label", failure)
        }
    }

    private fun tap(label: String, scroll: Boolean = false) {
        find(label, scroll).assertIsEnabled().performClick()
        compose.waitForIdle()
    }

    private fun awaitAbsent(label: String) {
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodes(hasText(label)).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText(label).assertDoesNotExist()
    }

    private fun assertMigrationReadEnabled(expected: Boolean) {
        val label = "로컬 자료 읽기"
        try {
            val button = find(label, scroll = true)
            if (expected) {
                compose.waitUntil(timeoutMillis = 10_000) {
                    compose.onAllNodes(hasText(label) and isEnabled()).fetchSemanticsNodes().size == 1
                }
                button.assertIsEnabled()
            } else {
                button.assertIsNotEnabled()
            }
        } catch (failure: Throwable) {
            dumpFailure("migration-read-state")
            throw failure
        }
    }

    @Test
    fun captureRemainingSharedPagesWithoutWrites() {
        val writes = AtomicInteger()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val completion = HomeCrewCompletionJournal(object : CompletionJournalStorage {
            override fun read(key: String): String? = null
            override fun write(key: String, value: String?): Boolean {
                writes.incrementAndGet()
                error("Fixture forbids journal writes")
            }
        }, "qa-r14-fixtures", owner.uid, house)
        val migration = HomeCrewLocalMigrationJournal(context, "qa-r14-fixtures", owner.uid, house)
        val snapshot = RemoteSnapshot(
            listOf(RemoteChore("qa-chore", "QA 설거지", "주방", 2, owner.uid, 1)),
            listOf(RemoteOccurrence("qa-occurrence", "qa-chore", sharedChoreToday().toEpochDay(),
                owner.uid, false, null, 1)),
            false, members
        )
        val remote = ReadOnlyRemote(MutableStateFlow(snapshot), writes)
        val households = ReadOnlyHouseholds(remote, completion, migration, members, writes)
        val readOnlySignIn = object : GoogleSignIn {
            private fun reject(): Nothing {
                writes.incrementAndGet()
                error("Read-only test forbids account changes")
            }
            override fun observeSession(context: android.content.Context) = reject()
            override suspend fun signIn(activity: android.app.Activity) = reject()
            override suspend fun signOut(context: android.content.Context) = reject()
            override suspend fun deleteAccount(activity: android.app.Activity) = reject()
            override suspend fun requestSharedDeletion(activity: android.app.Activity, expectedUid: String) = reject()
            override suspend fun sharedDeletionStatus(activity: android.app.Activity, expectedUid: String) =
                SharedDeletionState.READY
        }
        val page = mutableStateOf(Page.OWNER)
        fun show(next: Page) {
            compose.runOnIdle { page.value = next }
            compose.waitForIdle()
        }
        activityRule.scenario.onActivity { activity ->
            activity.setContent {
                HomeCrewTheme(darkTheme = false) {
                    key(page.value) {
                        when (page.value) {
                            Page.BOARD -> HomeCrewSharedWorkspace(
                                households, owner.uid, SharedHouseholdSummary(house, "QA 우리 집", 2, true),
                                ThemeMode.LIGHT, onCycleTheme = {}, onManage = {}, onAccount = {}, onLocal = {}
                            )
                            Page.OWNER -> HomeCrewSharedMemberManager(households, house, "QA 우리 집", owner.uid) {}
                            Page.MEMBER -> HomeCrewSharedMemberManager(households, house, "QA 우리 집", member.uid) {}
                            Page.CHORES -> HomeCrewSharedChorePreviewDialog(remote, completion, migration, house, "QA 우리 집", owner.uid) {}
                            Page.STAGE -> HomeCrewStagedMigrationManager(remote, migration, house, "QA 우리 집") {}
                            Page.DELETION -> HomeCrewAccountDeletionReviewDialog(households, readOnlySignIn, owner.uid) {}
                        }
                    }
                }
            }
        }
        device.dismissEmulatorLauncherAnrIfShown()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        find("구성원 2/8명")
        find("QA 소유자 (나)")
        find("소유권 이전", scroll = true)
        capture("P19-roster-fake")
        tap("소유권 이전")
        find("초대 코드는 무효화됩니다", substring = true)
        capture("P19-transfer-confirm-fake")
        tap("취소")
        assertEquals(0, writes.get())

        show(Page.MEMBER)
        find("QA 구성원 (나)", scroll = true)
        find("공동 공간 탈퇴", scroll = true)
        awaitAbsent("소유권 이전")
        awaitAbsent("구성원 제거")
        capture("P19-member-fake")

        show(Page.CHORES)
        find("실시간 연결")
        find("QA 설거지", scroll = true)
        capture("P20-shared-chore-fake")
        tap("로컬 자료 이전 준비", scroll = true)
        find("로컬 자료 이전")
        find("기존 공동 집안일이 있는 공간은 이전 대상에서 제외합니다.", scroll = true)
        assertMigrationReadEnabled(expected = false)
        capture("P21-migration-blocked-fake")
        remote.snapshots.value = snapshot.copy(chores = emptyList(), occurrences = emptyList())
        awaitAbsent("기존 공동 집안일이 있는 공간은 이전 대상에서 제외합니다.")
        assertMigrationReadEnabled(expected = true)
        capture("P21-migration-ready-fake")
        compose.onNodeWithContentDescription("뒤로").assertIsDisplayed().assertIsEnabled().performClick()
        compose.waitForIdle()
        find("실시간 연결")
        remote.snapshots.value = snapshot
        find("QA 설거지", scroll = true)
        remote.snapshots.value = snapshot.copy(mayBeStale = true)
        find("연결을 확인하고 있습니다. 서버에서 확인되지 않은 집안일은 표시하지 않습니다.")
        awaitAbsent("QA 설거지")
        capture("P20-offline-fake")

        show(Page.STAGE)
        find("반영 중 · 조회 잠김")
        find("분할 저장", scroll = true)
        find("최종 반영", scroll = true)
        capture("P22-publishing-fake")
        tap("숨겨진 반영분 되돌리기", scroll = true)
        find("로컬 원본은 삭제하지 않습니다", substring = true)
        capture("P22-rollback-confirm-fake")
        tap("취소")
        assertEquals(0, writes.get())

        show(Page.DELETION)
        find("소유 1개 · 참여 1개")
        find("다른 구성원에게 집 소유권을 넘기고 승인이 끝난 뒤 다시 시도하세요.", scroll = true)
        awaitAbsent("계정 삭제 요청")
        capture("P25-deletion-review-fake")
        households.preflightFails = true
        tap("서버 상태 다시 확인", scroll = true)
        find("서버 정리 상태를 확인할 수 없어 앱에서 삭제할 수 없습니다. 웹에서 삭제를 요청할 수 있어요.", scroll = true)
        awaitAbsent("계정 삭제 요청")
        awaitAbsent("계정 삭제")
        capture("P25-deletion-blocked-fake")
        remote.snapshots.value = snapshot
        show(Page.BOARD)
        find("공동 집 · QA 우리 집")
        find("QA 설거지", scroll = true)
        tap("일정")
        find("주")
        tap("집안일")
        find("집안일 검색")
        tap("통계")
        find("이번 달")
        tap("홈")
        remote.snapshots.value = snapshot.copy(chores = listOf(snapshot.chores.single().copy(name = "변경된 설거지")))
        find("변경된 설거지", scroll = true)
        remote.snapshots.value = snapshot.copy(mayBeStale = true)
        find("연결이 끊겨 공동 집 기록을 숨겼어요.", substring = true)
        awaitAbsent("변경된 설거지")
        remote.snapshots.value = snapshot.copy(members = listOf(member.copy(isOwner = true)))
        find("이 집을 열 수 없어요.", substring = true)
        awaitAbsent("QA 설거지")
        assertEquals("No destructive or remote write call may occur", 0, writes.get())
    }
}
