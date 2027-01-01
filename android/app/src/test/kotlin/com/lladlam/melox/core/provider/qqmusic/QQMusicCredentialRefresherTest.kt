package com.lladlam.melox.core.provider.qqmusic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QQMusicCredentialRefresherTest {
    @Test
    fun buildsRefreshPayloadReusingLoginChannel() {
        val session = QQMusicSessionStore.parse(
            "uin=123456; qqmusic_uin=123456; qm_keyst=old-key; qqmusic_key=old-key; login_type=2",
        )
        val payload = buildQQMusicCredentialRefreshPayload(session)

        val request = payload.getJSONObject("req_0")
        assertEquals("QQConnectLogin.LoginServer", request.getString("module"))
        assertEquals("QQLogin", request.getString("method"))
        val param = request.getJSONObject("param")
        assertEquals(123456L, param.getLong("musicid"))
        assertEquals("123456", param.getString("str_musicid"))
        assertEquals("old-key", param.getString("musickey"))
        assertEquals(7_776_000, param.getInt("expired_in"))

        val comm = payload.getJSONObject("comm")
        assertEquals("yqq.json", comm.getString("platform"))
        assertEquals(123456, comm.getLong("uin"))
        // QQ 登录 key 无 W_X 前缀，登录态类型应为 2。
        assertEquals(2, comm.getInt("tmeLoginType"))
    }

    @Test
    fun usesWechatLoginTypeForWechatKey() {
        val session = QQMusicSessionStore.parse(
            "login_type=1; wxuin=987654321; qm_keyst=W_X_new-key",
        )
        val payload = buildQQMusicCredentialRefreshPayload(session)
        assertEquals(1, payload.getJSONObject("comm").getInt("tmeLoginType"))
        assertEquals(987654321L, payload.getJSONObject("req_0").getJSONObject("param").getLong("musicid"))
    }

    @Test
    fun parsesRefreshResponse() {
        val refresh = parseQQMusicCredentialRefresh(
            """{"code":0,"req_0":{"code":0,"data":{"musickey":"new-key","refresh_token":"new-rt","access_token":"new-at"}}}""",
        )
        assertEquals(QQMusicCredentialRefreshResult("new-key", "new-rt", "new-at"), refresh)
    }

    @Test
    fun refreshPayloadCarriesLongLivedCredentials() {
        // 登录时已落盘的长期凭证：上一版续期一个都没带,服务端直接回 10006。
        val session = QQMusicSessionStore.parse(
            "uin=123456; qqmusic_uin=123456; qm_keyst=Q_H_L_old; login_type=2; " +
                "psrf_qqopenid=openid-1; psrf_qqaccess_token=at-1; psrf_qqrefresh_token=rt-1; " +
                "psrf_qqunionid=union-1; psrf_musickey_createtime=1722693959; euin=euin-1",
        )
        val param = buildQQMusicCredentialRefreshPayload(session).getJSONObject("req_0").getJSONObject("param")

        assertEquals("openid-1", param.getString("openid"))
        assertEquals("at-1", param.getString("access_token"))
        assertEquals("rt-1", param.getString("refresh_token"))
        assertEquals("union-1", param.getString("unionid"))
        assertEquals("euin-1", param.getString("encryptUin"))
        assertEquals("1722693959", param.getString("musickeyCreateTime"))
    }

    @Test
    fun rescuePayloadDropsDeadMusicKeyButKeepsOpenId() {
        val session = QQMusicSessionStore.parse(
            "uin=123456; qm_keyst=Q_H_L_dead; psrf_qqopenid=openid-1; " +
                "psrf_qqaccess_token=at-1; psrf_qqrefresh_token=rt-1",
        )
        val param = buildQQMusicCredentialRefreshPayload(session, keepExistingKey = false)
            .getJSONObject("req_0").getJSONObject("param")

        assertFalse(param.has("musickey"))
        assertFalse(param.has("refresh_token"))
        assertEquals("openid-1", param.getString("openid"))
        assertEquals("at-1", param.getString("access_token"))
    }

    @Test
    fun sessionExposesMusicKeyCreationTime() {
        val session = QQMusicSessionStore.parse("uin=1; qm_keyst=k; psrf_musickey_createtime=1722693959")
        assertEquals(1_722_693_959_000L, session.musicKeyCreatedAtMillis)
        assertEquals(0L, QQMusicSessionStore.parse("uin=1; qm_keyst=k").musicKeyCreatedAtMillis)
    }

    @Test
    fun acceptsCommunityEnvelopeAndRotatesCredentials() {
        val refresh = parseQQMusicCredentialRefresh(
            """{"code":0,"req1":{"code":0,"data":{"musickey":"new-key","refresh_token":"rt-2","access_token":"at-2","refresh_key":"rk-2","unionid":"union-2","loginType":2,"musickeyCreateTime":1722700000}}}""",
        )
        assertEquals("new-key", refresh?.musicKey)
        assertEquals("at-2", refresh?.accessToken)
        assertEquals("rk-2", refresh?.refreshKey)
        assertEquals(1722700000L, refresh?.musicKeyCreateTime)

        val merged = mergeQQMusicCredentialCookie(
            "uin=1; qm_keyst=old; psrf_qqaccess_token=at-1; psrf_qqopenid=openid-1; euin=e",
            refresh!!,
        )
        assertTrue(merged.contains("qm_keyst=new-key"))
        assertTrue(merged.contains("psrf_qqaccess_token=at-2"))
        assertTrue(merged.contains("psrf_qqrefresh_token=rt-2"))
        assertTrue(merged.contains("psrf_musickey_createtime=1722700000"))
        assertTrue(merged.contains("psrf_qqopenid=openid-1"))
        assertTrue(merged.contains("euin=e"))
        assertEquals(1_722_700_000_000L, QQMusicSessionStore.parse(merged).musicKeyCreatedAtMillis)
    }

    @Test
    fun reportsRefreshErrorCodeForDiagnosis() {
        assertEquals(1000, parseQQMusicRefreshCode("""{"code":0,"req_0":{"code":1000}}"""))
        assertEquals(10006, parseQQMusicRefreshCode("""{"code":0,"req_0":{"code":10006}}"""))
        assertEquals(-1, parseQQMusicRefreshCode("not json"))
    }

    @Test
    fun rejectsRefreshResponseWithoutUsableCredential() {
        assertNull(parseQQMusicCredentialRefresh("""{"code":0,"req_0":{"code":0,"data":{}}}"""))
        assertNull(parseQQMusicCredentialRefresh("""{"code":0,"req_0":{"code":301}}"""))
        assertNull(parseQQMusicCredentialRefresh("""not json"""))
        assertNull(parseQQMusicCredentialRefresh("""{"code":0}"""))
    }

    @Test
    fun mergesRefreshedKeyIntoExistingCookie() {
        val cookie =
            "uin=123456; qqmusic_uin=123456; qm_keyst=old-key; qqmusic_key=old-key; music_key=old-key; " +
                "login_type=2; psrf_qqopenid=openid-value; psrf_qqrefresh_token=old-rt; euin=abc"
        val merged = mergeQQMusicCredentialCookie(cookie, QQMusicCredentialRefreshResult("new-key", "new-rt"))

        // 三个键字段全部指向新 key，SessionStore 解析视角登录态仍然完整。
        val session = QQMusicSessionStore.parse(merged)
        assertEquals("123456", session.uin)
        assertEquals("new-key", session.musicKey)
        assertTrue(session.isLoggedIn)
        // 未知字段原样保留，psrf_qqrefresh_token 更新，缺席的 psrf_qqaccess_token 不凭空添加。
        assertTrue(merged.contains("login_type=2"))
        assertTrue(merged.contains("psrf_qqopenid=openid-value"))
        assertTrue(merged.contains("euin=abc"))
        assertTrue(merged.contains("psrf_qqrefresh_token=new-rt"))
        assertFalse(merged.contains("old-key"))
        assertFalse(merged.contains("old-rt"))
        assertFalse(merged.contains("psrf_qqaccess_token"))
    }
}
