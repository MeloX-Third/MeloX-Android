package com.lladlam.melox.ui.plugin

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.lladlam.melox.R
import com.lladlam.melox.core.music.provider.MusicProviderRegistry
import com.lladlam.melox.core.plugin.PluginInvoker
import com.lladlam.melox.core.plugin.PluginManager
import com.lladlam.melox.core.plugin.PluginMusicProvider
import com.lladlam.melox.core.plugin.PluginPackageStore
import com.lladlam.melox.ui.theme.MeloXTheme
import java.io.Closeable
import java.io.File
import java.util.UUID
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Stage the market archive in the test app's cache on a clean emulator. Never submit a login. */
class NeteaseLoginComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun phoneOpensThePhoneForm() = open(NeteaseLoginMethod.Phone, R.string.account_netease_phone_desc)
    @Test fun webOpensTheWebPage() = open(NeteaseLoginMethod.Web, R.string.account_tab_web)
    @Test fun qrOpensTheScannerPage() = open(NeteaseLoginMethod.Qr, R.string.account_netease_qr_title)

    private fun open(method: NeteaseLoginMethod, expected: Int) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val archive = File(context.cacheDir, "netease.melox-plugin")
        assumeTrue("Stage the NetEase market package in cache", archive.isFile)
        val root = File(context.cacheDir, "login-${UUID.randomUUID()}").apply { check(mkdirs()) }
        val sandbox = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = root
        }
        val factory = PluginManager.ProviderFactory { pkg ->
            val unused = PluginInvoker { _, _ -> error("Host sign-in must not invoke plugin JS") }
            PluginManager.LoadedProvider(PluginMusicProvider(pkg.manifest, unused, pkg.archiveSha256), Closeable {})
        }
        try {
            PluginManager(PluginPackageStore(sandbox), MusicProviderRegistry(emptyList()), factory).use { manager ->
                val source = manager.install(archive.readBytes()).sourceId
                manager.enable(source)
                val state = manager.plugins.value.getValue(source)
                compose.setContent { MeloXTheme { Column { SourceLogin(manager, state) } } }
                compose.onNodeWithText(context.getString(method.label)).assertIsDisplayed().performClick()
                val page = hasText(context.getString(expected)) and hasAnyAncestor(isDialog())
                compose.waitUntil(15_000) { compose.onAllNodes(page).fetchSemanticsNodes().isNotEmpty() }
                compose.onNode(page).assertIsDisplayed()
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
