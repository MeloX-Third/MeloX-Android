package com.lladlam.melox.ui.glass

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.lladlam.melox.ui.theme.isMeloXDarkTheme
import io.github.neoruaa.glasmio.core.GlassAppearance
import io.github.neoruaa.glasmio.core.LocalGlassAppearance
import io.github.neoruaa.glasmio.core.LocalGlassColors
import io.github.neoruaa.glasmio.core.defaultGlassColors
import io.github.neoruaa.glasmio.glass.LocalBlurBackdrop
import io.github.neoruaa.glasmio.glass.LocalGlassBackdrop
import io.github.neoruaa.glasmio.glass.render.backdrops.rememberCanvasBackdrop
import io.github.neoruaa.glasmio.ui.GlasmioMenu
import io.github.neoruaa.glasmio.ui.GlasmioMenuItem

/**
 * Glasmio-backed branch. Kept in its own file so the Android 7-11 path never
 * needs to resolve Glasmio classes while composing a menu.
 */
@RequiresApi(Build.VERSION_CODES.S)
@Composable
internal fun MeloXGlasmioSelectionMenu(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    items: List<MeloXGlassSelectionItem>,
    modifier: Modifier,
    anchorEnabled: Boolean,
    anchor: @Composable (onClick: () -> Unit) -> Unit,
) {
    val isDark = isMeloXDarkTheme()
    val accent = MaterialTheme.colorScheme.primary
    val glassColors = remember(isDark, accent) {
        defaultGlassColors(isDark = isDark, accent = accent)
    }
    val glassAppearance = remember { GlassAppearance(liquidGlassEnabled = true) }
    val fallbackBackdrop = rememberCanvasBackdrop(MaterialTheme.colorScheme.background)
    // 菜单是 Popup（独立窗口），同样需要跨窗口坐标换算。
    val backdrop = io.github.neoruaa.glasmio.glass.rememberCrossWindowBackdrop(
        LocalPlayerGlasmioBackdrop.current ?: fallbackBackdrop,
    )
    val scroll = rememberScrollState()
    MeloXGlasmioCaptureWhile(expanded)

    CompositionLocalProvider(
        LocalGlassColors provides glassColors,
        LocalGlassAppearance provides glassAppearance,
        LocalGlassBackdrop provides backdrop,
        LocalBlurBackdrop provides backdrop,
    ) {
        GlasmioMenu(
            expanded = expanded,
            onExpandedChange = onExpandedChange,
            itemCount = items.size,
            modifier = modifier,
            backdrop = backdrop,
            exportChildBackdrop = false,
            // The shared wrappers already own the click/long-press gesture for
            // their anchors. Disable Glasmio's built-in hold-to-open gesture so
            // it cannot fire on top of the caller's gesture (notably the
            // long-press-only message bubble), while still using the anchor for
            // source capture and morphing.
            anchorEnabled = false,
            anchor = { _ -> anchor { if (anchorEnabled) onExpandedChange(!expanded) } },
        ) { childBackdrop, close ->
            Column(
                Modifier.verticalScroll(scroll, enabled = scroll.maxValue > 0),
            ) {
                items.forEach { item ->
                    GlasmioMenuItem(
                        title = item.title,
                        onClick = {
                            close()
                            item.onClick()
                        },
                        checked = item.checked,
                        enabled = item.enabled,
                        backdrop = childBackdrop,
                    )
                }
            }
        }
    }
}
