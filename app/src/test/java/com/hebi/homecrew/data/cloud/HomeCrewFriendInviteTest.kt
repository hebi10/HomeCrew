package com.hebi.homecrew.data.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCrewFriendInviteTest {
    @Test fun acceptsAnExactInvitationOrAPlainCodeWithoutGuessingFromArbitraryText() {
        val code = "ABCD1234ABCD5678"
        val invite = friendInviteText(code)
        assertTrue(invite.startsWith("고루살림 초대 코드: ABCD-1234-ABCD-5678\n"))
        assertTrue(invite.contains("별명"))
        assertTrue(invite.contains("집 소유자가 승인"))
        assertEquals(code, friendInviteCode(invite))
        assertEquals(code, friendInviteCode(invite.replace("\n", "\r\n")))
        assertEquals(code, friendInviteCode(" abcd-1234-abcd-5678 "))
        assertNull(friendInviteCode("다른 메시지 $code"))
        assertNull(friendInviteCode("$invite $code"))
        assertNull(friendInviteCode("$invite\n$invite"))
        assertNull(friendInviteCode("1234"))
    }

    @Test fun oldHomeCrewInvitationsAreStillReadableWithoutAcceptingEditedMessages() {
        val legacy = "HomeCrew 초대 코드: ABCD-1234-ABCD-5678\n" +
            "설정 → 계정 → 친구·가족과 함께하기 → 초대 코드로 참여하기에서 이 메시지를 붙여넣으세요. 한 번만 사용할 수 있어요."
        assertEquals("ABCD1234ABCD5678", friendInviteCode(legacy))
        assertEquals("ABCD1234ABCD5678", friendInviteCode(legacy.substringBefore('\n')))
        assertNull(friendInviteCode(legacy.replace("HomeCrew", "고루살림")))
        assertNull(friendInviteCode(legacy + "\n추가 안내"))
        assertNull(friendInviteCode("ABCD-1234-ABCD-5678".repeat(16)))
    }
}
