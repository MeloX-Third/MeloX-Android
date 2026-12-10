package com.lladlam.melox.ui.glass

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.neoruaa.glasmio.ui.GlasmioAlertButtonLayout
import io.github.neoruaa.glasmio.ui.GlasmioAlertButtonRole
import io.github.neoruaa.glasmio.ui.GlasmioAlertButtonSpec
import io.github.neoruaa.glasmio.ui.GlasmioAlertDialog

/** A dialog action shared by the Glasmio path (API 31+) and the legacy glass path. */
data class MeloXAlertButton(
    val label: String,
    val onClick: () -> Unit,
    val cancel: Boolean = false,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
)

@RequiresApi(Build.VERSION_CODES.S)
@Composable
internal fun MeloXGlasmioAlertDialogImpl(
    visible: Boolean,
    onDismiss: () -> Unit,
    title: String,
    buttons: List<MeloXAlertButton>,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    GlasmioAlertDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        title = title,
        buttonLayout = if (buttons.size > 2) {
            GlasmioAlertButtonLayout.Stacked
        } else {
            GlasmioAlertButtonLayout.SideBySide
        },
        buttons = buttons.map { button ->
            GlasmioAlertButtonSpec(
                label = button.label,
                onClick = button.onClick,
                role = when {
                    button.destructive -> GlasmioAlertButtonRole.Destructive
                    button.cancel -> GlasmioAlertButtonRole.Cancel
                    else -> GlasmioAlertButtonRole.Default
                },
                enabled = button.enabled,
            )
        },
        modifier = modifier,
        content = content,
    )
}

/**
 * Unified alert dialog: Glasmio on API 31+, custom glass on API 24-30.
 *
 * The title is always passed here, not written into [content]. A blank title
 * draws no title row on the legacy path, but Glasmio still reserves an empty
 * headline row, so only pass a blank title when the dialog has no heading.
 */
@Composable
fun MeloXAlertDialog(
    visible: Boolean,
    onDismiss: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    maxHeightFraction: Float? = null,
    buttons: List<MeloXAlertButton> = emptyList(),
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val useGlasmio = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    if (useGlasmio) {
        MeloXGlasmioAlertDialogImpl(
            visible = visible,
            onDismiss = onDismiss,
            title = title,
            buttons = buttons,
            modifier = modifier,
            content = content,
        )
    } else {
        MeloXGlassDialog(
            visible = visible,
            onDismiss = onDismiss,
            modifier = modifier,
            maxHeightFraction = maxHeightFraction,
            content = {
                if (title.isNotBlank()) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(12.dp))
                }
                content()
                if (buttons.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        buttons.forEach { button ->
                            TextButton(onClick = button.onClick, enabled = button.enabled) {
                                Text(
                                    text = button.label,
                                    color = if (button.destructive) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                )
                            }
                        }
                    }
                }
            },
        )
    }
}
