package com.hebi.homecrew.data.cloud

import java.util.UUID

internal data class SharedHouseholdSummary(
    val id: String,
    val name: String,
    val memberCount: Int,
    val isOwner: Boolean
) {
    init {
        requireValidCloudId(id)
        require(normalizeCloudHouseholdName(name) == name)
        require(memberCount in 1..8)
    }
}

internal data class SharedHouseholdCreateRequest(
    val name: String,
    val requestId: String,
    val displayName: String? = null
) {
    init {
        require(normalizeCloudHouseholdName(name) == name)
        require(UUID.fromString(requestId).toString() == requestId)
        if (displayName != null) require(normalizeSharedMemberName(displayName) == displayName)
    }
}

internal fun sharedHouseholdCreateRequest(name: String, requestId: String, displayName: String? = null) =
    SharedHouseholdCreateRequest(normalizeCloudHouseholdName(name), requestId, displayName?.let(::normalizeSharedMemberName))

internal data class SharedInvitePreview(val name: String, val expiresAtMs: Long) {
    init {
        require(normalizeCloudHouseholdName(name) == name && expiresAtMs > 0)
    }
}

internal enum class SharedInviteStatus { ACTIVE, PENDING, REJECTED, REVOKED }
internal enum class SharedInviteAction { APPROVE, REJECT, REVOKE, CANCEL }
internal data class SharedInviteTicket(
    val requestId: String,
    val name: String,
    val displayName: String?,
    val expiresAtMs: Long,
    val status: SharedInviteStatus
) {
    init {
        require(UUID.fromString(requestId).toString() == requestId)
        require(normalizeCloudHouseholdName(name) == name && expiresAtMs > 0)
        require((status == SharedInviteStatus.PENDING) == (displayName != null))
        if (displayName != null) require(normalizeSharedMemberName(displayName) == displayName)
    }
}

internal data class SharedTransfer(val memberUid: String, val transferId: String, val expiresAtMs: Long) {
    init {
        require(memberUid.isNotBlank() && UUID.fromString(transferId).toString() == transferId && expiresAtMs > 0)
    }
}
internal enum class SharedTransferAction { ACCEPT_TRANSFER, DECLINE_TRANSFER, CANCEL_TRANSFER }

internal interface HomeCrewSharedHouseholdGateway {
    fun choreGateway(): RemoteHouseholdChoreGateway
    fun completionJournal(householdId: String): HomeCrewCompletionJournal
    fun migrationJournal(householdId: String): HomeCrewLocalMigrationJournal
    suspend fun deletionPreflight(): AccountDeletionPreflight
    suspend fun roster(householdId: String): SharedHouseholdRoster
    suspend fun renameMember(householdId: String, memberUid: String, displayName: String, expectedRosterDigest: String)
    suspend fun changeMembership(householdId: String, memberUid: String, action: SharedMembershipAction, expectedRosterDigest: String)
    suspend fun list(): List<SharedHouseholdSummary>
    suspend fun create(request: SharedHouseholdCreateRequest): String
    suspend fun renameHousehold(householdId: String, expectedName: String, name: String): Unit =
        error("Server name update unavailable")
    suspend fun invite(householdId: String): HomeCrewCloudInvite
    // Remain source-compatible with older test gateways. No production path may join directly.
    suspend fun join(code: String): String = error("Owner approval required")
    suspend fun previewInvite(code: String): SharedInvitePreview = error("Invite preview unavailable")
    suspend fun requestJoin(code: String, displayName: String, expectedName: String): Unit =
        error("Owner approval required")
    suspend fun invitations(householdId: String? = null): List<SharedInviteTicket> = emptyList()
    suspend fun resolveInvite(ticket: SharedInviteTicket, action: SharedInviteAction): Unit =
        error("Invite review unavailable")
    suspend fun respondToTransfer(
        householdId: String, transfer: SharedTransfer, action: SharedTransferAction, expectedRosterDigest: String
    ): Unit = error("Ownership transfer unavailable")
}

// A development preview must be explicitly pinned to a non-production project.
// This gate never enables the release variant and does not configure Firebase.
internal fun canUseSharedHouseholdPreview(
    enabled: Boolean,
    actualProjectId: String?,
    allowedProjectId: String
): Boolean = enabled &&
    allowedProjectId.matches(Regex("[a-z][a-z0-9-]{4,29}")) &&
    allowedProjectId != "homecrew-1b14b" &&
    actualProjectId == allowedProjectId

internal enum class SharedMembershipAction { LEAVE, REMOVE, TRANSFER }

internal data class SharedHouseholdRoster(
    val members: List<RemoteHouseholdMember>,
    val digest: String,
    val transferBlocked: Boolean,
    val transfer: SharedTransfer? = null
) {
    init {
        require(digest.matches(Regex("[a-f0-9]{64}")))
        require(members.size in 1..8 && members.count { it.isOwner } == 1)
        require(members.map { it.uid }.distinct().size == members.size)
        if (transfer != null) require(!transferBlocked && members.any { it.uid == transfer.memberUid && !it.isOwner })
    }
}

internal fun normalizeSharedMemberName(value: String): String {
    val name = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFC).trim()
    require(name.length in 1..12 && !name.codePoints().anyMatch { codePoint ->
        Character.getType(codePoint) in setOf(Character.CONTROL.toInt(), Character.FORMAT.toInt(), Character.SURROGATE.toInt())
    })
    return name
}

internal data class AccountDeletionSpace(val householdId: String, val name: String, val role: String) {
    init {
        requireValidCloudId(householdId)
        require(name.isNotBlank() && name.length <= 80)
        require(role == "OWNER" || role == "MEMBER")
    }
}

internal data class AccountDeletionPreflight(
    val spaces: List<AccountDeletionSpace>,
    val ownerCount: Int,
    val memberCount: Int,
    val indexIssues: Int,
    val lockedSpaces: Int,
    val dataCategories: List<String>
) {
    init {
        require(spaces.size <= 50 && spaces.map { it.householdId }.distinct().size == spaces.size)
        require(ownerCount == spaces.count { it.role == "OWNER" } &&
            memberCount == spaces.count { it.role == "MEMBER" })
        require(indexIssues in 0..100 && lockedSpaces in 0..spaces.size)
    }
}
