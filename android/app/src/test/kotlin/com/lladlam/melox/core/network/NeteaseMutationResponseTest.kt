package com.lladlam.melox.core.network

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class NeteaseMutationResponseTest {
    @Test fun outerSuccessDoesNotHideRejectedFavorite() {
        val response = JSONObject().put("code", 200).put("body", JSONObject().put("code", 403))
        val error = runCatching { response.requireNeteaseMutationAccepted("收藏操作") }.exceptionOrNull()
        assertEquals(403, (error as NeteaseRequestException).code)
    }

    @Test fun outerFailureWinsAndFlatSuccessStillWorks() {
        val response = JSONObject().put("code", 401).put("body", JSONObject().put("code", 200))
        assertEquals(401, neteaseMutationCode(response))
        val flat = JSONObject().put("code", 200)
        assertSame(flat, flat.requireNeteaseMutationAccepted("收藏操作"))
    }
}
