package com.lladlam.melox.core.provider.qqmusic

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

internal data class QQMusicCredentialRefreshResult(
    val musicKey: String,
    val refreshToken: String? = null,
    val accessToken: String? = null,
    val refreshKey: String? = null,
    val token: String? = null,
    val expiresAt: String? = null,
    val unionId: String? = null,
    val loginType: Int? = null,
    /** 服务端下发的 musickey 生成时间（秒，0 = 未返回）。 */
    val musicKeyCreateTime: Long = 0L,
)

/** 一次续期尝试的结果；失败时保留 [code]/[body] 供日志定性，不抛异常。 */
private class QQMusicRefreshAttempt(
    val result: QQMusicCredentialRefreshResult?,
    val code: Int,
    val body: String,
)

/**
 * QQ 音乐登录态续期。
 *
 * qm_keyst（musickey）服务端寿命只有 72 小时（登录/续期响应里的 `keyExpiresIn`，
 * 社区实测口径一致），登录响应返回的 `refresh_token`/`access_token`/`openid`
 * 才是长期凭证：`access_token` 有效 90 天。因此按社区成熟实现
 * （liuran001/MusicBot-Go `plugins/qqmusic/refresh.go`、LDP924/auto-checkin
 * `qmcommon.py`）做两件事：
 *
 * 1. **每 20 小时续一次**，判断依据是服务端写进 cookie 的
 *    `psrf_musickey_createtime`（缺省退回上次续期时间），而不是"距上次刷新满 72h"
 *    —— 上一版把节流设成 72h，正好等于 key 寿命，每次都在给已死的 key 续命。
 * 2. **带上刷新凭证**；一级续期（musickey + refresh_token）失败后，再用
 *    openid + access_token 走同一接口救活一次，这样即使 3 天没打开 App
 *    也能在下一次启动时把登录态换回来。
 *
 * 续期失败只记日志并保留现有登录态（行为退回重新扫码），不清凭证、不弹 UI。
 */
object QQMusicCredentialRefresher {
    private const val TAG = "MeloXQQCredential"
    private const val REFRESH_ENDPOINT =
        "https://u.y.qq.com/cgi-bin/musicu.fcg?format=json&inCharset=utf-8&outCharset=utf-8"
    private const val REFRESH_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "Chrome/124.0.0.0 Safari/537.36 MeloX/0.5"

    /** 社区实现取值 20h（key 寿命 72h，留 3 倍以上余量，也避开风控）。 */
    private const val REFRESH_INTERVAL_MS = 20L * 60 * 60 * 1_000

    /** 进程常驻（后台播放数天不重启）时也要续期，最短 6h 检查一次。 */
    private const val IDLE_RECHECK_MS = 6L * 60 * 60 * 1_000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 单飞锁：防止并发场景下同一凭证被重复消耗。 */
    private val mutex = Mutex()
    private var started = false

    /** 冷启动调用一次；之后由进程内循环按 key 年龄补续，不依赖重启。 */
    fun start(context: Context) {
        synchronized(this) {
            if (started) return
            started = true
        }
        val appContext = context.applicationContext
        scope.launch {
            while (true) {
                runCatching { refreshIfStale(appContext) }
                    .onFailure { Log.w(TAG, "QQ音乐登录态续期异常", it) }
                val wait = runCatching { nextCheckDelayMs(appContext) }
                    .getOrDefault(REFRESH_INTERVAL_MS)
                delay(wait)
            }
        }
    }

    /** 主会话与独立播放会话各自独立续期；未登录的槽位直接跳过。 */
    suspend fun refreshIfStale(
        context: Context,
        httpClient: OkHttpClient = com.lladlam.melox.core.network.MeloXHttpClient.shared,
    ): Unit = mutex.withLock {
        refreshSlotIfStale(context, httpClient, playback = false)
        refreshSlotIfStale(context, httpClient, playback = true)
    }

    /** 下一次检查的等待时间：取各已登录槽位剩余寿命的最小值，夹在 [6h, 20h]。 */
    private fun nextCheckDelayMs(context: Context): Long {
        val now = System.currentTimeMillis()
        var remaining = Long.MAX_VALUE
        for (playback in listOf(false, true)) {
            val session = QQMusicSessionStore.read(context, playback)
            if (!session.isLoggedIn) continue
            val issuedAt = session.musicKeyCreatedAtMillis
                .takeIf { it > 0 }
                ?: QQMusicSessionStore.lastCredentialRefreshAt(context, playback)
            if (issuedAt <= 0) continue
            remaining = minOf(remaining, issuedAt + REFRESH_INTERVAL_MS - now)
        }
        return remaining.coerceIn(IDLE_RECHECK_MS, REFRESH_INTERVAL_MS)
    }

    private suspend fun refreshSlotIfStale(
        context: Context,
        httpClient: OkHttpClient,
        playback: Boolean,
    ) {
        val session = QQMusicSessionStore.read(context, playback)
        if (!session.isLoggedIn) return
        val now = System.currentTimeMillis()
        val issuedAt = session.musicKeyCreatedAtMillis
            .takeIf { it > 0 }
            ?: QQMusicSessionStore.lastCredentialRefreshAt(context, playback)
        if (issuedAt > 0 && now - issuedAt < REFRESH_INTERVAL_MS) return

        // 一级：带现有 musickey + refresh_token；二级：只带 openid + access_token 救活已过期的 key。
        val primary = refreshCredential(session, httpClient, keepExistingKey = true)
        val attempt = if (primary.result != null) {
            primary
        } else {
            refreshCredential(session, httpClient, keepExistingKey = false)
        }
        val refresh = attempt.result
        if (refresh == null) {
            Log.i(
                TAG,
                "QQ音乐登录态续期未成功（playback=$playback，code=${attempt.code}），保留现有登录：${attempt.body}",
            )
            return
        }
        val merged = mergeQQMusicCredentialCookie(session.cookie, refresh)
        runCatching { QQMusicSessionStore.write(context, merged, playback) }
            .onFailure {
                Log.w(TAG, "QQ音乐续期凭证写回失败（playback=$playback）", it)
                return
            }
        QQMusicSessionStore.markCredentialRefreshed(context, playback, now)
        Log.i(
            TAG,
            "QQ音乐登录态续期完成（playback=$playback，keyChanged=${refresh.musicKey != session.musicKey}" +
                "，createdAt=${refresh.musicKeyCreateTime}）",
        )
    }

    private suspend fun refreshCredential(
        session: QQMusicSession,
        httpClient: OkHttpClient,
        keepExistingKey: Boolean,
    ): QQMusicRefreshAttempt = withContext(Dispatchers.IO) {
        val payload = buildQQMusicCredentialRefreshPayload(session, keepExistingKey)
        val request = Request.Builder()
            .url(REFRESH_ENDPOINT)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .header("Referer", "https://y.qq.com/")
            .header("Origin", "https://y.qq.com")
            .header("Cookie", session.cookie)
            .header("User-Agent", REFRESH_USER_AGENT)
            .build()
        runCatching {
            httpClient.newCall(request).execute().use { response ->
                val body = response.body.string()
                if (!response.isSuccessful) {
                    return@use QQMusicRefreshAttempt(null, response.code, body.take(300))
                }
                QQMusicRefreshAttempt(
                    result = parseQQMusicCredentialRefresh(body),
                    code = parseQQMusicRefreshCode(body),
                    body = body.take(300),
                )
            }
        }.getOrElse { QQMusicRefreshAttempt(null, -1, it.message.orEmpty().take(300)) }
    }
}

/**
 * 续期请求复用扫码登录已验证可用的 QQConnectLogin.LoginServer/QQLogin 通道
 * （同一 URL、同一 `req_0` 键、同样不需要 sign），只是把 param 从授权码换成
 * 现有凭证。字段集对齐 MusicBot-Go `renewCookie`：
 * musickey + refresh_token 走一级，openid + access_token 走二级救活。
 */
internal fun buildQQMusicCredentialRefreshPayload(
    session: QQMusicSession,
    keepExistingKey: Boolean = true,
): JSONObject {
    val cookies = qqMusicCookieValues(session.cookie)
    fun cookie(vararg names: String): String? = names.firstNotNullOfOrNull { cookies[it] }

    val param = JSONObject()
        .put("expired_in", 7_776_000)
        .put("onlyNeedAccessToken", 0)
        .put("forceRefreshToken", 0)
        .put("musicid", session.uin.toLongOrNull() ?: 0L)
        .put("str_musicid", session.uin)
    if (keepExistingKey) {
        param.put("musickey", session.musicKey)
        // 扫码登录写 psrf_qqrefresh_token / wxrefresh_token，手机号登录写 refresh_key/token。
        cookie("psrf_qqrefresh_token", "wxrefresh_token", "refresh_key", "token")
            ?.let { param.put("refresh_token", it) }
        cookie("qm_refresh_key", "refresh_key")?.let { param.put("refresh_key", it) }
    }
    cookie("psrf_qqopenid", "wxopenid")?.let {
        param.put("openid", it)
        param.put("psrf_qqopenid", it)
    }
    cookie("psrf_qqaccess_token")?.let { param.put("access_token", it) }
    cookie("psrf_access_token_expiresAt")?.let { param.put("expired_at", it) }
    cookie("psrf_musickey_createtime")?.let { param.put("musickeyCreateTime", it) }
    cookie("psrf_qqunionid")?.let { param.put("unionid", it) }
    cookie("euin")?.let { param.put("encryptUin", it) }

    return JSONObject()
        .put("code", 0)
        .put(
            "comm",
            JSONObject()
                .put("ct", 24)
                .put("cv", 4_747_474)
                .put("platform", "yqq.json")
                .put("chid", "0")
                .put("uin", session.uin.toLongOrNull() ?: 0L)
                .put("g_tk", 5381)
                .put("g_tk_new_20200303", 5381)
                .put("format", "json")
                .put("inCharset", "utf-8")
                .put("outCharset", "utf-8")
                .put("notice", 0)
                .put("needNewCode", 1)
                // 微信登录的 key（W_X 前缀）与 QQ 登录的登录态类型不同，沿用收藏夹的判定。
                .put("tmeLoginType", qqMusicLoginType(session.musicKey)),
        )
        .put(
            "req_0",
            JSONObject()
                .put("code", 0)
                .put("module", "QQConnectLogin.LoginServer")
                .put("method", "QQLogin")
                .put("param", param),
        )
}

/**
 * 解析续期响应：`req_0`（本仓库登录通道）与 `req1`（jsososo/MusicBot 写法）
 * 两种键名都接受；缺 musickey 视为失败。
 */
internal fun parseQQMusicCredentialRefresh(body: String): QQMusicCredentialRefreshResult? {
    val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
    val request = root.optJSONObject("req_0") ?: root.optJSONObject("req1") ?: return null
    if (root.optInt("code", -1) != 0 || request.optInt("code", -1) != 0) return null
    val data = request.optJSONObject("data") ?: return null
    val musicKey = data.optString("musickey")
    if (musicKey.isBlank()) return null
    return QQMusicCredentialRefreshResult(
        musicKey = musicKey,
        refreshToken = data.optString("refresh_token").takeIf(String::isNotBlank),
        accessToken = data.optString("access_token").takeIf(String::isNotBlank),
        refreshKey = data.optString("refresh_key").takeIf(String::isNotBlank),
        token = data.optString("token").takeIf(String::isNotBlank),
        expiresAt = data.optString("expired_at").takeIf(String::isNotBlank),
        unionId = data.optString("unionid").takeIf(String::isNotBlank),
        loginType = data.optInt("loginType", data.optInt("login_type", 0)).takeIf { it != 0 },
        musicKeyCreateTime = data.optLong("musickeyCreateTime"),
    )
}

/** 仅用于日志：取出信封里的业务错误码（`1000` = 登录态失效，`10006` = 参数不成立）。 */
internal fun parseQQMusicRefreshCode(body: String): Int {
    val root = runCatching { JSONObject(body) }.getOrNull() ?: return -1
    val envelope = root.optInt("code", -1)
    if (envelope != 0) return envelope
    val request = root.optJSONObject("req_0") ?: root.optJSONObject("req1") ?: return -1
    return request.optInt("code", -1)
}

/**
 * 就地合并而非整串重建：手机号登录等路径写入的字段（token / refresh_key / 其余
 * psrf_*）不在扫码凭证模型里，保序替换键字段才能兼容全部登录路径。
 * 响应里返回的刷新凭证一律写回，形成滑动续期（`access_token` 有效 90 天）。
 */
internal fun mergeQQMusicCredentialCookie(
    cookie: String,
    refresh: QQMusicCredentialRefreshResult,
): String {
    val fields = qqMusicCookieValues(cookie).toMutableMap()
    fields["qm_keyst"] = refresh.musicKey
    fields["qqmusic_key"] = refresh.musicKey
    fields["music_key"] = refresh.musicKey
    refresh.refreshToken?.let { fields["psrf_qqrefresh_token"] = it }
    refresh.accessToken?.let { fields["psrf_qqaccess_token"] = it }
    refresh.refreshKey?.let {
        fields["qm_refresh_key"] = it
        fields["refresh_key"] = it
    }
    refresh.token?.let { fields["token"] = it }
    refresh.expiresAt?.let { fields["psrf_access_token_expiresAt"] = it }
    refresh.unionId?.let { fields["psrf_qqunionid"] = it }
    refresh.loginType?.let { fields["login_type"] = it.toString() }
    if (refresh.musicKeyCreateTime > 0) {
        fields["psrf_musickey_createtime"] = refresh.musicKeyCreateTime.toString()
    }
    return fields.entries.joinToString("; ") { (name, value) -> "$name=$value" }
}

/** 保序拆 cookie；与 SessionStore 的解析口径一致。 */
internal fun qqMusicCookieValues(cookie: String): LinkedHashMap<String, String> {
    val fields = linkedMapOf<String, String>()
    cookie.split(';')
        .map(String::trim)
        .filter { it.indexOf('=') > 0 }
        .forEach { entry ->
            val separator = entry.indexOf('=')
            fields[entry.substring(0, separator).trim()] = entry.substring(separator + 1).trim()
        }
    return fields
}
