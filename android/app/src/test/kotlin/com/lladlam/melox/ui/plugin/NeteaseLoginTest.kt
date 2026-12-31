package com.lladlam.melox.ui.plugin

import com.lladlam.melox.BuildConfig
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.model.SourceId
import com.lladlam.melox.core.plugin.PluginArchiveReader
import com.lladlam.melox.core.plugin.PluginAuthentication
import com.lladlam.melox.core.plugin.PluginCapability
import com.lladlam.melox.core.plugin.PluginManager
import com.lladlam.melox.core.plugin.PluginManifest
import com.lladlam.melox.core.plugin.PluginNativeSignIn
import com.lladlam.melox.core.plugin.PluginUiEntry
import com.lladlam.melox.core.plugin.PluginUiSlot
import com.lladlam.melox.ui.plugin.NeteaseLoginMethod.*
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NeteaseLoginTest {
    private val manifest = PluginManifest(
        requireNotNull(SourceId.parse("plugin:org.melox.netease")), "网易云音乐", "0.2.1", 1, "index.js",
        setOf(PluginCapability.UserInterface), setOf("music.163.com"),
        PluginAuthentication("apiToken", "Cookie", "MUSIC_U=", setOf("music.163.com")),
        contributions = listOf(PluginUiEntry("login", "登录", PluginUiSlot.PluginDetails)),
    )
    private val market = PluginManager.State(manifest, PluginManager.Status.Enabled, integrityChecked = true,
        archiveSha256 = "35377be08a2f6133c96e4b3097b5ae0cced89c585f888f2e3941c9906a093a5d")

    @Test fun marketArchiveOffersAllThreeChoicesWithoutIndependentAccess() {
        val state = System.getenv("MELOX_NETEASE_MARKET_PACKAGE")?.let { path ->
            val pkg = PluginArchiveReader.read(File(path).readBytes())
            assertEquals(market.archiveSha256, pkg.archiveSha256)
            market.copy(manifest = pkg.manifest, integrityChecked = pkg.integrityChecked)
        } ?: market
        assertTrue(state.manifest.loginMethods.isEmpty())
        assertEquals(MusicSource.Netease, linkedLoginTarget(state))
        assertFalse(PluginNativeSignIn.allowed(state, PluginNativeSignIn.Mode.NeteaseSms))
        assertEquals(listOf(Phone, Web, Qr), neteaseLoginMethods(state, phoneEnabled = true))
        assertEquals(listOf(Web, Qr), neteaseLoginMethods(state, phoneEnabled = false))
    }

    @Test fun customQrAndMethodOrderDoNotHideDeclaredNativeChoices() {
        val dev = market.copy(
            archiveSha256 = "79ab0ca485ab4fd4705d6a1e6ce029767ff132f0c3efc767b1df263ee5576a31",
            manifest = manifest.copy(loginMethods = listOf("qr:entry:login", Qr.wire, Web.wire, Phone.wire)),
        )
        assertNull(linkedLoginTarget(dev))
        if (BuildConfig.BUILD_TYPE !in setOf("debug", "debugPerf") || !BuildConfig.APPLICATION_ID.endsWith(".dev")) {
            assertTrue(neteaseLoginMethods(dev, true).isEmpty())
            return
        }
        assertEquals(listOf(Phone, Web, Qr), neteaseLoginMethods(dev, true))
        assertEquals(listOf(Web, Qr), neteaseLoginMethods(dev, false))
        val webOnly = dev.copy(manifest = manifest.copy(loginMethods = listOf(Web.wire)))
        assertEquals(listOf(Web), neteaseLoginMethods(webOnly, true))
    }

    @Test fun disabledOrUntrustedPackageCannotOpenHostLogin() {
        for (state in listOf(
            market.copy(integrityChecked = false),
            market.copy(status = PluginManager.Status.Disabled),
            market.copy(archiveSha256 = "0".repeat(64)),
            market.copy(manifest = manifest.copy(authentication = null)),
        )) assertTrue(neteaseLoginMethods(state, true).isEmpty())
    }
}
