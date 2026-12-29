package com.hebi.homecrew.data.cloud

import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class HomeCrewInviteApprovalTest {
    private val id = UUID.randomUUID().toString()

    @Test fun nicknameIsExplicitAndIndependentFromDeviceRecords() {
        val request = sharedHouseholdCreateRequest("  우리 집 ", id, "  해비 ")
        assertEquals("해비", request.displayName)
        assertEquals("우리 집", request.name)
        assertThrows(IllegalArgumentException::class.java) { sharedHouseholdCreateRequest("우리 집", id, "   ") }
        assertThrows(IllegalArgumentException::class.java) { sharedHouseholdCreateRequest("우리 집", id, "a".repeat(13)) }
    }

    @Test fun reviewsRequireOpaqueIdsAndOnlyPendingTicketsContainNames() {
        val pending = SharedInviteTicket(id, "우리 집", "동거인", 1000, SharedInviteStatus.PENDING)
        assertThrows(IllegalArgumentException::class.java) { pending.copy(displayName = null) }
        assertThrows(IllegalArgumentException::class.java) { pending.copy(requestId = "bad/id") }
        assertThrows(IllegalArgumentException::class.java) { pending.copy(expiresAtMs = 0L) }
        assertThrows(IllegalArgumentException::class.java) { pending.copy(displayName = "이름\u200B") }
        for (status in listOf(SharedInviteStatus.ACTIVE, SharedInviteStatus.REJECTED, SharedInviteStatus.REVOKED)) {
            assertThrows(IllegalArgumentException::class.java) { pending.copy(status = status) }
            assertEquals(status, pending.copy(status = status, displayName = null).status)
        }
    }
}
