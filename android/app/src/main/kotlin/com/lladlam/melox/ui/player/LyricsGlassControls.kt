package com.lladlam.melox.ui.player

import android.widget.Toast
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.lladlam.melox.playback.vocalsep.*
import com.lladlam.melox.ui.glass.*
import com.lladlam.melox.ui.settings.MeloXSettingsPreferences
import com.lladlam.melox.ui.settings.MeloXSettingsRuntime

internal fun captionToggle(current: Int, available: Int, previous: Int): Int = when {
    current and available != 0 -> 0
    previous and available != 0 -> previous and available
    available and 1 != 0 -> 1
    else -> available and 2
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LyricsGlassControls(mediaId: String?, modifier: Modifier, interact: () -> Unit) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val captions by MeloXProviderLyricsLoader.captions.collectAsState()
    val available = if (captions.first == mediaId) captions.second else 0
    val current = (if (MeloXSettingsRuntime.showLyricTranslation) 1 else 0) or
        (if (MeloXSettingsRuntime.showLyricRomanization) 2 else 0)
    val lit = current and available != 0
    var menu by remember(mediaId) { mutableStateOf(false) }
    fun save(next: Int) {
        interact()
        val remembered = if (next != 0) next else current
        if (remembered != 0) MeloXSettingsPreferences.setInt(context, "lyrics_last_captions", remembered)
        MeloXSettingsPreferences.setBoolean(context, "lyrics_translation", next and 1 != 0)
        MeloXSettingsPreferences.setBoolean(context, "lyrics_romanization", next and 2 != 0)
    }

    val state by Separation.state.collectAsState()
    val vocals = state.mode == VocalSeparationMode.VOCALS
    val label = if (vocals) "人声" else "伴奏"
    val currentInteract by rememberUpdatedState(interact)
    val height by animateDpAsState(if (state.enabled) 96.dp else 44.dp, label = "separationHeight")
    val fill by animateFloatAsState(if (state.enabled) 1f - state.ratio else 0f, label = "separationFill")
    LaunchedEffect(state.error) {
        if (state.error) Toast.makeText(context, "分离引擎不可用，已恢复原声", Toast.LENGTH_SHORT).show()
    }

    Row(modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom) {
        Box {
            Box(Modifier.size(44.dp).meloXGlassSurface(CircleShape,
                surfaceColor = if (lit) Color.White.copy(alpha = .90f) else Color.White.copy(alpha = .13f))
                .clip(CircleShape).semantics { contentDescription = "译文与音译"; selected = lit }
                .combinedClickable(enabled = available != 0, onLongClickLabel = "选择辅助歌词",
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        interact()
                        menu = true
                    }) {
                    save(captionToggle(current, available, MeloXSettingsPreferences.int(context, "lyrics_last_captions", 1)))
                }, contentAlignment = Alignment.Center) {
                MeloXSymbolIcon(MeloXSymbol.Lyrics, Modifier.size(23.dp),
                    if (lit) Color.Black else Color.White.copy(alpha = if (available == 0) .4f else 1f), iconSize = 21.sp)
            }
            if (menu) {
                val offset = with(androidx.compose.ui.platform.LocalDensity.current) { (-114).dp.roundToPx() }
                Popup(alignment = Alignment.TopStart, offset = androidx.compose.ui.unit.IntOffset(0, offset),
                    onDismissRequest = { menu = false }, properties = PopupProperties(focusable = true)) {
                    Column(Modifier.width(178.dp).meloXGlassSurface(RoundedCornerShape(24.dp),
                        surfaceColor = Color(0xDC242428)).padding(5.dp)) {
                        listOf("译文", "音译").forEachIndexed { i, title ->
                            val flag = 1 shl i
                            val enabled = available and flag != 0
                            Row(Modifier.fillMaxWidth().height(46.dp).clip(CircleShape)
                                .clickable(enabled) { save(current xor flag) }.padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(title, color = Color.White.copy(alpha = if (enabled) 1f else .4f), fontSize = 16.sp)
                                if (current and flag != 0 && enabled) MeloXSymbolIcon(MeloXSymbol.Check, Modifier.size(18.dp), Color.White)
                            }
                        }
                    }
                }
            }
        }
        Box(Modifier.width(44.dp).height(height).meloXGlassSurface(CircleShape, surfaceColor = Color.White.copy(alpha = .15f))
            .clip(CircleShape).semantics {
                contentDescription = "伴奏与人声分离"
                stateDescription = if (state.enabled) "$label ${((1f - state.ratio) * 100).toInt()}%" else "关闭"
                setProgress { Separation.adjust(1f - it); Separation.finish(0f); true }
                progressBarRangeInfo = ProgressBarRangeInfo(if (state.enabled) 1f - state.ratio else 0f, 0f..1f)
            }.pointerInput(mediaId) {
                var start = 0f
                var value = 0f
                detectVerticalDragGestures(
                    onDragStart = {
                        currentInteract()
                        start = Separation.state.value.ratio
                        value = if (Separation.state.value.enabled) start else 1f
                    },
                    onDragEnd = { Separation.finish(start) },
                    onDragCancel = { Separation.finish(start) },
                ) { change, delta ->
                    change.consume()
                    value = (value + delta / 96.dp.toPx()).coerceIn(0f, 1f)
                    Separation.adjust(value)
                    currentInteract()
                }
            }.combinedClickable(onLongClickLabel = "切换人声与伴奏", onLongClick = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                interact()
                Separation.toggle(true)
            }) {
                interact()
                if (!state.enabled && !VocalSepModels.modelFile(context).isFile) {
                    Toast.makeText(context, "立体声中心分离 · 可在歌词设置中导入 AI 模型", Toast.LENGTH_SHORT).show()
                }
                Separation.toggle(false)
            }, contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.fillMaxWidth().fillMaxHeight(fill.coerceIn(0f, 1f)).background(Color.White.copy(alpha = .9f)))
            if (state.enabled && height > 76.dp) {
                Text(label, Modifier.align(Alignment.TopCenter).padding(top = 14.dp),
                    color = if (fill > .78f) Color.Black else Color.White, fontSize = 12.sp)
            }
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                MeloXSymbolIcon(if (vocals && state.enabled) MeloXSymbol.Microphone else MeloXSymbol.MusicNote,
                    Modifier.size(22.dp), if (fill > .23f) Color.Black else Color.White, iconSize = 20.sp)
            }
        }
    }
}
