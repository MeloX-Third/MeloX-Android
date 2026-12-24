package com.lladlam.melox.core.network

import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class NeteaseMembershipTest {
    private val now = 1_798_000_000_000L
    private val day = 86_400_000L

    @Test
    fun activeSvipTakesPriorityAndUsesItsOwnExpiry() {
        val response = reply(vipExpiry = now + 30 * day, svipExpiry = now + 2 * day + 1)
        response.getJSONObject("data").put("redVipLevel", 7)

        assertEquals(
            MeloXNeteaseMembership(MeloXNeteaseMembershipType.SVIP, remainingDays = 3, level = 7),
            decodeNeteaseMembership(response, 42L, now + day),
        )
    }

    @Test
    fun expiredSvipFallsBackToActiveVip() {
        val response = reply(vipExpiry = now + 1, svipExpiry = now)

        assertEquals(
            MeloXNeteaseMembership(MeloXNeteaseMembershipType.VIP, remainingDays = 1, level = null),
            decodeNeteaseMembership(response, 42L, now),
        )
    }

    @Test
    fun expiredVipAndStandaloneMusicPackageAreNotAnActiveMembership() {
        val response = reply(vipExpiry = now - 1)
        response.getJSONObject("data").put("musicPackage", JSONObject().put("expireTime", now + day))

        assertNull(decodeNeteaseMembership(response, 42L, now))
    }

    @Test
    fun rejectedOrMismatchedResponseIsNotReportedAsInactive() {
        assertThrows(IOException::class.java) { decodeNeteaseMembership(reply(), 43L, now) }
        assertThrows(IOException::class.java) { decodeNeteaseMembership(JSONObject().put("code", 401), 42L, now) }
    }

    private fun reply(vipExpiry: Long = 0L, svipExpiry: Long = 0L) = JSONObject()
        .put("code", 200)
        .put(
            "data",
            JSONObject()
                .put("userId", 42L)
                .put("now", now)
                .put("associator", JSONObject().put("expireTime", vipExpiry))
                .put("redplus", JSONObject().put("expireTime", svipExpiry)),
        )
}
