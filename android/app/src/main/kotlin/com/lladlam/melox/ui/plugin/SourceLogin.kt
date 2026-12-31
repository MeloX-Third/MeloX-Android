package com.lladlam.melox.ui.plugin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lladlam.melox.R
import com.lladlam.melox.core.account.rememberNeteaseSessionStore
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.network.NeteaseSearchClient
import com.lladlam.melox.core.plugin.*
import com.lladlam.melox.core.plugin.PluginNativeSignIn.Mode
import com.lladlam.melox.core.remoteconfig.MeloXRemoteConfigPolicy
import com.lladlam.melox.ui.account.*
import com.lladlam.melox.ui.glass.*
import kotlinx.coroutines.*
import org.json.JSONObject

private const val NeteasePluginId = "plugin:org.melox.netease"

internal enum class NeteaseLoginMethod(val wire: String, val label: Int) {
    Phone("phone:neteaseSms", R.string.account_netease_phone_title),
    Web("web:neteaseWeb", R.string.account_tab_web),
    Qr("qr:neteaseQr", R.string.account_netease_qr_entry),
}

/** These are UI choices only. A link-only package must still use the built-in account flow. */
internal fun neteaseLoginMethods(state: PluginManager.State, phoneEnabled: Boolean): List<NeteaseLoginMethod> {
    val manifest = state.manifest
    if (manifest.sourceId.value != NeteasePluginId ||
        (linkedLoginTarget(state) != MusicSource.Netease && !PluginNativeSignIn.allowed(state, Mode.NeteaseSms))
    ) return emptyList()
    return NeteaseLoginMethod.entries.filter { method ->
        (method != NeteaseLoginMethod.Phone || phoneEnabled) &&
            (manifest.loginMethods.isEmpty() || method.wire in manifest.loginMethods)
    }
}

private fun defaults(id: String) = when (id) {
    NeteasePluginId -> NeteaseLoginMethod.entries.map { it.wire }
    "plugin:org.melox.qqmusic" -> listOf("phone:qqSms", "qr:qqQr", "qr:wechatQr")
    "plugin:org.melox.kugou", "plugin:org.melox.kugou-lite" -> listOf("qr:kugouQr")
    "plugin:org.melox.kuwo" -> listOf("phone:kuwoSms")
    "plugin:org.melox.qishui" -> listOf("qr:qishuiCar")
    "plugin:org.melox.youtube-music" -> listOf("web:youtubeWeb")
    else -> emptyList()
}

@Composable
internal fun SourceLogin(manager: PluginManager, state: PluginManager.State): Set<String> = key(state.revision) {
    SourceLoginContent(manager, state)
}

@Composable
private fun SourceLoginContent(manager: PluginManager, state: PluginManager.State): Set<String> {
    val m = state.manifest
    val id = m.sourceId
    val context = LocalContext.current
    val declared = m.loginMethods.ifEmpty { defaults(id.value) }
    val linked = linkedLoginTarget(state)
    val neteaseMethods = if (id.value == NeteasePluginId) {
        neteaseLoginMethods(state, MeloXRemoteConfigPolicy.capabilityEnabled(context, "netease_phone_login"))
    } else emptyList()
    if (linked != null) {
        LinkedSourceLogin(manager, state, linked, neteaseMethods)
        return setOf("login")
    }
    if (neteaseMethods.isNotEmpty()) {
        NeteaseLoginEntries(manager, state, neteaseMethods)
        // Leave explicitly declared custom QR entries to PluginUiEntries.
        return if ("qr:entry:login" in declared) emptySet() else setOf("login")
    }
    if (m.authentication?.type == "oauth2Pkce") return emptySet<String>()
    val entries = m.contributions.filter { it.slot == PluginUiSlot.PluginDetails }
    val methods = declared.filter { method ->
        when {
            method.startsWith("qr:entry:") -> entries.any { method == "qr:entry:${it.id}" }
            id.value == NeteasePluginId -> false
            else -> Mode.entries.any { it.wire == method.substringAfter(':') && PluginNativeSignIn.allowed(state, it) }
        }
    }.toMutableList()
    // Unreviewed packages can use their own isolated QR entry only.
    if (methods.isEmpty() && id.value == NeteasePluginId && entries.any { it.id == "login" } &&
        (m.loginMethods.isEmpty() || "qr:neteaseQr" in declared)) methods += "qr:entry:login"
    val consumed = methods.filter { it.startsWith("qr:entry:") }.map { it.substringAfterLast(':') }.toMutableSet()
    if (declared.isNotEmpty() && defaults(id.value).isNotEmpty()) consumed += "login"
    if (methods.isEmpty()) {
        if (declared.isNotEmpty() || (m.authentication?.type in setOf("apiToken", "session") && entries.none { it.id == "login" }))
            Text("当前插件版本暂不支持直接登录。请检查插件更新。", Modifier.padding(16.dp))
    } else {
        var show by remember { mutableStateOf(false) }
        MeloXPreferenceGroup {
            MeloXPreferenceRow(title = "登录 ${m.name}", showTopSeparator = false, onClick = { show = true })
        }
        if (show) {
            val close = { show = false }
            val only = methods.singleOrNull()
            if (only != null && only.startsWith("qr:entry:")) {
                PluginUiDialog(manager, id, state, entries.first { it.id == only.substringAfterLast(':') }, null, "", loginPage = true, close = close)
            } else Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp)) {
                        TextButton(onClick = close) { Text("‹ 返回") }
                        Text("登录 ${m.name}", style = MaterialTheme.typography.headlineLarge)
                        for (method in methods) key(method) {
                            if (method.startsWith("qr:entry:")) {
                                val entry = entries.first { it.id == method.substringAfterLast(':') }
                                var opened by remember { mutableStateOf(false) }
                                TextButton(onClick = { opened = true }) { Text(entry.title) }
                                if (opened) PluginUiDialog(manager, id, state, entry, null, "", loginPage = true) { opened = false }
                            } else {
                                val wire = method.substringAfter(':')
                                val label = when (wire) {
                                    "qqQr" -> "使用 QQ 扫码登录"
                                    "wechatQr" -> "使用微信扫码登录"
                                    "youtubeWeb" -> "使用网页登录"
                                    "qishuiCar" -> "汽水音乐车机扫码登录"
                                    else -> if (method.startsWith("phone:")) "手机号登录" else "扫码登录"
                                }
                                PluginNativeSignInControl(manager, state, JSONObject().put("value", wire).put("label", label), true) { close() }
                                if (wire == "youtubeWeb") PluginNativeSignInControl(manager, state,
                                    JSONObject().put("value", "youtubeChannel").put("label", "选择频道"), true) { close() }
                            }
                        }
                    }
                }
            }
        }
    }
    return consumed
}

@Composable
internal fun NeteaseLoginRows(methods: List<NeteaseLoginMethod>, enabled: Boolean, select: (NeteaseLoginMethod) -> Unit) {
    MeloXPreferenceGroup {
        methods.forEachIndexed { index, method ->
            MeloXPreferenceRow(
                title = stringResource(method.label),
                showTopSeparator = index > 0,
                onClick = if (enabled) ({ select(method) }) else null,
            )
        }
    }
}

@Composable
private fun NeteaseLoginEntries(manager: PluginManager, state: PluginManager.State, methods: List<NeteaseLoginMethod>) {
    var selected by remember(methods) { mutableStateOf<NeteaseLoginMethod?>(null) }
    NeteaseLoginRows(methods, enabled = true) { selected = it }
    val initial = selected ?: return
    val close = { selected = null }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            NeteaseSourceLogin(manager, state, methods, initial, close)
        }
    }
}

@Composable
private fun NeteaseSourceLogin(
    manager: PluginManager,
    state: PluginManager.State,
    methods: List<NeteaseLoginMethod>,
    initial: NeteaseLoginMethod,
    close: () -> Unit,
) {
    val context = LocalContext.current
    val session = rememberNeteaseSessionStore()
    val vault = remember { PluginAccountVault(context, state.manifest.sourceId) }
    val stamp = remember { vault.sessionStamp() }
    val scope = rememberCoroutineScope()
    var method by remember(initial) { mutableStateOf(initial) }
    var pending by remember { mutableStateOf<Pair<String, String>?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val back = { if (method == initial) close() else method = initial }
    val accept: suspend (String) -> Result<Unit> = { raw ->
        try {
            val token = checkNotNull(PluginNativeSignIn.neteaseToken(raw))
            val profile = NeteaseSearchClient().accountProfile("MUSIC_U=$token")
            check(profile.userId > 0 && manager.plugins.value[state.manifest.sourceId] === state)
            currentCoroutineContext().ensureActive()
            pending = profile.userId.toString() to token
            Result.success(Unit)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { Result.failure(IllegalStateException("网易云音乐账号验证失败")) }
    }
    val candidate = pending
    if (candidate != null) {
        Column(Modifier.safeDrawingPadding().padding(24.dp)) {
            Text("使用网易云音乐账号 ${candidate.first} 登录？", style = MaterialTheme.typography.headlineSmall)
            Text("仅用于此插件，不会替换原音乐源或播放账号。")
            failure?.let { Text(it) }
            Button(enabled = !saving, onClick = {
                saving = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            manager.commitReviewedAccount(state) {
                                check(PluginNativeSignIn.allowed(state, Mode.NeteaseSms) && vault.sessionStamp() == stamp)
                                vault.importTokenAndActivate("网易云音乐 · ${candidate.first}", candidate.second,
                                    requireNotNull(state.manifest.authentication), candidate.first)
                            }
                        }
                        close()
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { failure = "账号或插件已变化，请重新登录。" }
                    finally { saving = false }
                }
            }) { Text("确认登录") }
            TextButton(enabled = !saving, onClick = close) { Text("取消") }
        }
    } else when (method) {
        NeteaseLoginMethod.Phone -> {
            val engine = remember { PluginNativeSignIn.open(context, manager, state, Mode.NeteaseSms) }
            DisposableEffect(engine) { onDispose { engine.close() } }
            MeloXPhoneCodeLoginScreen(serviceName = stringResource(R.string.account_netease), brandColor = Color(0xFFE60026),
                description = stringResource(R.string.account_netease_phone_desc), onClose = close,
                onSendCode = { _, phone -> runCatching { engine.requestSms(phone); Unit } },
                onSubmitCode = { _, _, code -> runCatching { engine.verifySms(code); engine.confirm(); close() } },
                onWebLogin = if (NeteaseLoginMethod.Web in methods) ({ method = NeteaseLoginMethod.Web }) else null,
                onQrLogin = if (NeteaseLoginMethod.Qr in methods) ({ method = NeteaseLoginMethod.Qr }) else null)
        }
        NeteaseLoginMethod.Web -> NeteaseLoginScreen(session, back, {}, pluginWeb = accept)
        NeteaseLoginMethod.Qr -> NeteaseQrLoginScreen(session, back, {}, pluginQr = accept)
    }
}
