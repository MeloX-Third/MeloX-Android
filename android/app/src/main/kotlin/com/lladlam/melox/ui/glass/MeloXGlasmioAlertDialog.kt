package com.lladlam.melox.ui.glass

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.neoruaa.glasmio.ui.GlasmioAlertDialog

/**
 * Glasmio-backed alert dialog for API 31+. Kept separate to avoid classloading
 * on Android 7-11, while maintaining a shared API with the legacy fallback.
 */
@RequiresApi(Build.VERSION_CODES.S)
@Composable
internal fun MeloXGlasmioAlertDialogImpl(
    visible: Boolean,
    onDismiss: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    GlasmioAlertDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        title = title,
        modifier = modifier,
        content = content,
    )
}

/**
 * Unified alert dialog: Glasmio on API 31+, custom glass on API 24-30.
 *
 * Usage is identical to MeiloX's GlasmioAlertDialog. The host dismisses the
 * dialog before invoking callbacks to allow state updates without leaving
 * the dialog open.
 */
@Composable
fun MeloXAlertDialog(
    visible: Boolean,
    onDismiss: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    maxHeightFraction: Float? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val useGlasmio = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    
    if (useGlasmio) {
        MeloXGlasmioAlertDialogImpl(
            visible = visible,
            onDismiss = onDismiss,
            title = title,
            modifier = modifier,
            content = content,
        )
    } else {
        // Legacy fallback: use existing MeloXGlassDialog with same appearance
        MeloXGlassDialog(
            visible = visible,
            onDismiss = onDismiss,
            modifier = modifier,
            maxHeightFraction = maxHeightFraction,
            content = content,
        )
    }
}
