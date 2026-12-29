package com.hebi.homecrew.data.cloud

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.google.firebase.functions.FirebaseFunctions
import com.hebi.homecrew.R
import kotlinx.coroutines.tasks.await

internal fun homeCrewSharedHouseholdGateway(
    context: Context,
    accountUid: String
): HomeCrewSharedHouseholdGateway? {
    if (!context.resources.getBoolean(R.bool.homecrew_shared_households_preview)) return null
    val app = FirebaseApp.getApps(context).firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }
        ?: return null
    if (!canUseSharedHouseholdPreview(
            context.resources.getBoolean(R.bool.homecrew_shared_households_preview),
            app.options.projectId,
            context.getString(R.string.homecrew_shared_households_preview_project)
        )) return null
    HomeCrewIntegrity.install(app)
    val auth = FirebaseAuth.getInstance(app)
    if (auth.currentUser?.uid != accountUid) return null
    return FirebaseSharedHouseholdGateway(
        accountUid, auth, FirebaseFirestore.getInstance(app),
        FirebaseFunctions.getInstance(app, "asia-northeast3"),
        requireNotNull(app.options.projectId), AndroidCompletionJournalStorage(context), context.applicationContext
    )
}

private class FirebaseSharedHouseholdGateway(
    private val uid: String,
    private val auth: FirebaseAuth,
    private val firestore: FirebaseFirestore,
    private val functions: FirebaseFunctions,
    private val projectId: String,
    private val journalStorage: CompletionJournalStorage,
    private val context: Context
) : HomeCrewSharedHouseholdGateway {
    private val households = HomeCrewFirestoreHouseholds(auth, firestore)
    private val invites = HomeCrewFirebaseInvites(auth, functions)

    private fun verifySession() {
        check(auth.currentUser?.uid == uid) { "Account changed" }
    }

    override fun choreGateway(): RemoteHouseholdChoreGateway {
        return HomeCrewRemoteSyncGateway(auth, firestore, functions, boundUid = uid)
    }

    override fun completionJournal(householdId: String): HomeCrewCompletionJournal =
        HomeCrewCompletionJournal(journalStorage, projectId, uid, householdId)

    override fun migrationJournal(householdId: String): HomeCrewLocalMigrationJournal =
        HomeCrewLocalMigrationJournal(context, projectId, uid, householdId)

    private suspend fun memberCall(name: String, payload: Map<String, Any>): Map<*, *> {
        verifySession()
        val result = functions.sharedCall(name, payload) as? Map<*, *>
            ?: error("Invalid membership response")
        verifySession()
        return result
    }

    override suspend fun deletionPreflight(): AccountDeletionPreflight {
        val response = memberCall("getAccountDeletionPreflight", emptyMap())
        check(response["requiresCleanupReview"] == true && response["deletionAllowed"] == false)
        fun count(key: String): Int {
            val n = response[key] as Number
            return n.toInt().also { check(n.toDouble() == it.toDouble()) }
        }
        val spaces = (response["spaces"] as List<*>).map { item ->
            val value = item as Map<*, *>
            AccountDeletionSpace(value["householdId"] as String, value["name"] as String, value["role"] as String)
        }
        val labels = linkedMapOf(
            "hasProfiles" to "구성원 표시명", "hasMigrationStage" to "데이터 이전 임시 자료",
            "hasInvites" to "초대 기록", "hasTaskReferences" to "집안일 및 반복 배정",
            "hasOccurrenceReferences" to "회차 및 완료 기록", "hasOperationReferences" to "서버 작업 이력",
            "hasAccountMetadata" to "계정 관리 자료"
        )
        val categories = labels.entries.filter { (key, _) -> response[key] as Boolean }.map { it.value }
        return AccountDeletionPreflight(spaces, count("ownerCount"), count("memberCount"),
            count("indexIssues"), count("lockedSpaces"), categories)
    }

    override suspend fun roster(householdId: String): SharedHouseholdRoster {
        requireValidCloudId(householdId)
        val result = memberCall("getHouseholdRoster", mapOf("householdId" to householdId))
        check(result["householdId"] == householdId)
        val members = (result["members"] as List<*>).map { raw ->
            val item = raw as Map<*, *>
            val name = (item["displayName"] as? String)?.also { check(normalizeSharedMemberName(it) == it) }
            RemoteHouseholdMember(item["uid"] as String, item["isOwner"] as Boolean, name)
        }
        check(members.any { it.uid == uid })
        val transfer = (result["transfer"] as? Map<*, *>)?.let { item ->
            SharedTransfer(item["memberUid"] as String, item["transferId"] as String,
                (item["expiresAtMs"] as Number).toLong())
        }
        return SharedHouseholdRoster(members.sortedWith(compareBy({ !it.isOwner }, { it.uid })),
            result["rosterDigest"] as String, result["transferBlocked"] as Boolean, transfer)
    }

    override suspend fun renameMember(householdId: String, memberUid: String, displayName: String, expectedRosterDigest: String) {
        requireValidCloudId(householdId)
        require(expectedRosterDigest.matches(Regex("[a-f0-9]{64}")))
        val result = memberCall("updateHouseholdMemberName", mapOf(
            "householdId" to householdId, "memberUid" to memberUid,
            "displayName" to normalizeSharedMemberName(displayName), "expectedRosterDigest" to expectedRosterDigest
        ))
        check(result["updated"] == true)
    }

    override suspend fun changeMembership(householdId: String, memberUid: String, action: SharedMembershipAction, expectedRosterDigest: String) {
        requireValidCloudId(householdId)
        require(expectedRosterDigest.matches(Regex("[a-f0-9]{64}")))
        val result = memberCall("changeHouseholdMembership", mapOf(
            "householdId" to householdId, "memberUid" to memberUid,
            "action" to action.name, "expectedRosterDigest" to expectedRosterDigest
        ))
        check(result["changed"] == true && result["action"] == action.name)
    }

    override suspend fun list(): List<SharedHouseholdSummary> {
        verifySession()
        val index = firestore.collection("users").document(uid).collection("households")
            .limit(51).get(Source.SERVER).await()
        verifySession()
        check(index.size() <= 50) { "Household limit exceeded" }
        val result = index.documents.map { record ->
            verifySession()
            val home = checkNotNull(households.read(record.id)) { "Missing household" }
            verifySession()
            SharedHouseholdSummary(home.id, home.name, home.memberCount, home.ownerUid == uid)
        }
        verifySession()
        return result.sortedWith(compareBy({ it.name }, { it.id }))
    }

    override suspend fun create(request: SharedHouseholdCreateRequest): String {
        verifySession()
        val payload = mutableMapOf("name" to request.name, "requestId" to request.requestId)
        request.displayName?.let { payload["displayName"] = it }
        val response = memberCall("createSharedHousehold", payload)
        verifySession()
        return (response["householdId"] as? String)?.also(::requireValidCloudId)
            ?: error("Missing household")
    }

    override suspend fun renameHousehold(householdId: String, expectedName: String, name: String) {
        requireValidCloudId(householdId)
        val response = memberCall("renameSharedHousehold", mapOf("householdId" to householdId,
            "expectedName" to expectedName, "name" to normalizeCloudHouseholdName(name)))
        check(response["householdId"] == householdId)
    }

    override suspend fun invite(householdId: String): HomeCrewCloudInvite {
        verifySession()
        val result = invites.create(householdId)
        verifySession()
        check(result.householdId == householdId)
        return result
    }

    private suspend fun <T> withInviteSession(block: suspend () -> T): T {
        verifySession()
        val result = block()
        verifySession()
        return result
    }

    override suspend fun previewInvite(code: String) = withInviteSession { invites.preview(code) }
    override suspend fun requestJoin(code: String, displayName: String, expectedName: String) =
        withInviteSession { invites.request(code, displayName, expectedName) }
    override suspend fun invitations(householdId: String?) = withInviteSession { invites.list(householdId) }
    override suspend fun resolveInvite(ticket: SharedInviteTicket, action: SharedInviteAction) =
        withInviteSession { invites.resolve(ticket, action) }

    override suspend fun respondToTransfer(
        householdId: String, transfer: SharedTransfer, action: SharedTransferAction, expectedRosterDigest: String
    ) {
        requireValidCloudId(householdId)
        require(expectedRosterDigest.matches(Regex("[a-f0-9]{64}")))
        val result = memberCall("changeHouseholdMembership", mapOf(
            "householdId" to householdId, "memberUid" to transfer.memberUid,
            "transferId" to transfer.transferId, "action" to action.name, "expectedRosterDigest" to expectedRosterDigest
        ))
        check(result["changed"] == true && result["action"] == action.name)
    }
}
