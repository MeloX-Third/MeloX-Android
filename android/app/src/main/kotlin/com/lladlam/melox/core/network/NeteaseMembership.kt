package com.lladlam.melox.core.network

import java.io.IOException
import org.json.JSONObject

internal enum class MeloXNeteaseMembershipType { VIP, SVIP }

internal data class MeloXNeteaseMembership(
    val type: MeloXNeteaseMembershipType,
    val remainingDays: Int,
    val level: Int?,
)

internal fun decodeNeteaseMembership(
    response: JSONObject,
    expectedUserId: Long,
    nowMillis: Long,
): MeloXNeteaseMembership? {
    val data = response.optJSONObject("data")
    if (response.optInt("code") != 200 || data == null || expectedUserId <= 0 ||
        data.optLong("userId") != expectedUserId
    ) {
        throw IOException("网易云未返回当前账号的会员状态")
    }
    val now = data.optLong("now").takeIf { it > 0L } ?: nowMillis
    val svipExpiry = data.optJSONObject("redplus")?.optLong("expireTime") ?: 0L
    val vipExpiry = data.optJSONObject("associator")?.optLong("expireTime") ?: 0L
    val (type, expiry) = when {
        svipExpiry > now -> MeloXNeteaseMembershipType.SVIP to svipExpiry
        vipExpiry > now -> MeloXNeteaseMembershipType.VIP to vipExpiry
        else -> return null
    }
    val millisPerDay = 86_400_000L
    val remainingDays = ((expiry - now - 1L) / millisPerDay + 1L).toInt()
    val level = data.optInt("redVipLevel").takeIf { it > 0 }
    return MeloXNeteaseMembership(type, remainingDays, level)
}
