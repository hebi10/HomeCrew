package com.hebi.homecrew.data.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeCrewFriendInviteTest {
    @Test fun acceptsAnExactInvitationOrAPlainCodeWithoutGuessingFromArbitraryText() {
        val code = "ABCD1234ABCD5678"
        val invite = friendInviteText(code)
        assertEquals(code, friendInviteCode(invite))
        assertEquals(code, friendInviteCode(invite.replace("\n", "\r\n")))
        assertEquals(code, friendInviteCode(" abcd-1234-abcd-5678 "))
        assertNull(friendInviteCode("다른 메시지 $code"))
        assertNull(friendInviteCode("$invite $code"))
        assertNull(friendInviteCode("$invite\n$invite"))
        assertNull(friendInviteCode("1234"))
    }
}
