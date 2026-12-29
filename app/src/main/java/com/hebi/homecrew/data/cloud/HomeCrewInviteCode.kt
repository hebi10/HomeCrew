package com.hebi.homecrew.data.cloud

import java.util.Locale

internal fun normalizeHomeCrewInviteCode(value: String): String {
    val code = value.trim().uppercase(Locale.ROOT).replace("-", "")
    require(code.matches(Regex("[0-9A-F]{16}"))) { "Invalid invite code format" }
    return code
}

private const val FRIEND_INVITE_PREFIX = "고루살림 초대 코드: "
private const val FRIEND_INVITE_GUIDE =
    "계정 메뉴에서 이 메시지를 붙여넣고 별명을 입력해 참여를 요청하세요. 집 소유자가 승인하면 함께 집안일을 나눌 수 있어요."

private const val LEGACY_INVITE_PREFIX = "HomeCrew 초대 코드: "
private const val LEGACY_INVITE_GUIDE =
    "설정 → 계정 → 친구·가족과 함께하기 → 초대 코드로 참여하기에서 이 메시지를 붙여넣으세요. 한 번만 사용할 수 있어요."

internal fun friendInviteText(code: String): String {
    val formatted = normalizeHomeCrewInviteCode(code).chunked(4).joinToString("-")
    return "$FRIEND_INVITE_PREFIX$formatted\n$FRIEND_INVITE_GUIDE"
}

internal fun friendInviteCode(input: String): String? {
    if (input.length > 256) return null
    val message = input.trim().replace("\r\n", "\n")
    val code = when {
        message.startsWith(FRIEND_INVITE_PREFIX) ->
            message.removePrefix(FRIEND_INVITE_PREFIX).removeSuffix("\n$FRIEND_INVITE_GUIDE")
        message.startsWith(LEGACY_INVITE_PREFIX) ->
            message.removePrefix(LEGACY_INVITE_PREFIX).removeSuffix("\n$LEGACY_INVITE_GUIDE")
        else -> message
    }
    return runCatching { normalizeHomeCrewInviteCode(code) }.getOrNull()
}

internal data class HomeCrewCloudInvite(
    val inviteCode: String,
    val householdId: String,
    val expiresAtMs: Long
)
