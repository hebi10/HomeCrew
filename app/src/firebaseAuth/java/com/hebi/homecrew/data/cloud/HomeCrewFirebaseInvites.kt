package com.hebi.homecrew.data.cloud

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.tasks.await

/**
 * Invitations are server-authoritative. They do not migrate Room or change local
 * members; FIREBASE-05 must resolve mapping and synchronization explicitly.
 */
internal class HomeCrewFirebaseInvites(
    private val auth: FirebaseAuth,
    private val functions: FirebaseFunctions
) {
    suspend fun create(householdId: String): HomeCrewCloudInvite {
        signedIn()
        requireValidCloudId(householdId)
        val data = invoke("createHouseholdInvite", mapOf("householdId" to householdId))
        return HomeCrewCloudInvite(
            inviteCode = data["inviteCode"] as? String ?: error("Invalid invite response"),
            householdId = data["householdId"] as? String ?: error("Missing household"),
            expiresAtMs = (data["expiresAtMs"] as? Number)?.toLong()
                ?: error("Invalid invite expiration")
        )
    }

    suspend fun preview(inviteCode: String): SharedInvitePreview {
        val data = invoke("previewHouseholdInvite", mapOf("inviteCode" to normalizeHomeCrewInviteCode(inviteCode)))
        return SharedInvitePreview(data["name"] as String, (data["expiresAtMs"] as Number).toLong())
    }

    suspend fun request(inviteCode: String, displayName: String, expectedName: String) {
        val data = invoke("requestHouseholdJoin", mapOf(
            "inviteCode" to normalizeHomeCrewInviteCode(inviteCode),
            "displayName" to normalizeSharedMemberName(displayName),
            "expectedName" to normalizeCloudHouseholdName(expectedName)
        ))
        check(data["status"] == "pending" && data["householdId"] == null)
    }

    suspend fun list(householdId: String?): List<SharedInviteTicket> {
        val args = if (householdId == null) emptyMap() else {
            requireValidCloudId(householdId)
            mapOf("householdId" to householdId)
        }
        val rows = invoke("listHouseholdInvites", args)["invites"] as List<*>
        check(rows.size <= 10)
        return rows.map { raw ->
            val item = raw as Map<*, *>
            val status = SharedInviteStatus.valueOf((item["status"] as String).uppercase())
            if (householdId == null) check(status != SharedInviteStatus.ACTIVE)
            else check(status == SharedInviteStatus.ACTIVE || status == SharedInviteStatus.PENDING)
            SharedInviteTicket(item["requestId"] as String, item["name"] as String,
                item["displayName"] as? String, (item["expiresAtMs"] as Number).toLong(), status)
        }.sortedWith(compareBy({ it.status != SharedInviteStatus.PENDING }, { it.expiresAtMs }))
    }

    suspend fun resolve(ticket: SharedInviteTicket, action: SharedInviteAction) {
        val args = mutableMapOf("requestId" to ticket.requestId, "action" to action.name)
        ticket.displayName?.let { args["expectedDisplayName"] = it }
        val response = invoke("resolveHouseholdInvite", args)
        val status = when (action) {
            SharedInviteAction.APPROVE -> "used"
            SharedInviteAction.REJECT -> "rejected"
            SharedInviteAction.REVOKE -> "revoked"
            SharedInviteAction.CANCEL -> "cancelled"
        }
        check(response["status"] == status)
    }

    suspend fun leave(householdId: String) {
        signedIn()
        requireValidCloudId(householdId)
        invoke("leaveHousehold", mapOf("householdId" to householdId))
    }

    suspend fun ensureOwnerIndex(householdId: String) {
        signedIn()
        requireValidCloudId(householdId)
        invoke("ensureHouseholdOwnerIndex", mapOf("householdId" to householdId))
    }

    private suspend fun invoke(
        name: String,
        arguments: Map<String, String>
    ): Map<*, *> {
        val userId = requireNotNull(auth.currentUser?.uid)
        val value = functions.getHttpsCallable(name).call(arguments).await().data
        check(auth.currentUser?.uid == userId) { "Account changed" }
        return value as? Map<*, *> ?: error("Malformed cloud response")
    }

    private fun signedIn() {
        check(!auth.currentUser?.uid.isNullOrBlank()) { "Firebase sign-in required" }
    }
}
