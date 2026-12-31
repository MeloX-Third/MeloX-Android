package com.lladlam.melox.ui.player

import android.widget.Toast
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.draw.drawWithCache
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
import androidx.compose.ui.semantics.clearAndSetSemantics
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
internal fun LyricsGlassControls(mediaId: String?, modifier: Modifier, interact: () -> Unit, interactive: Boolean = true) {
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
    var modes by remember(mediaId) { mutableStateOf(false) }
    val shape = RoundedCornerShape(11.dp)
    fun rememberChoice() = Separation.saveChoice(context)
    val vocals = state.mode == VocalSeparationMode.VOCALS
    val label = if (vocals) "人声" else "伴奏"
    val currentInteract by rememberUpdatedState(interact)
    val height by animateDpAsState(if (state.enabled) 96.dp else 36.dp, label = "separationHeight")
    val fill by animateFloatAsState(if (state.enabled) 1f - state.ratio else 0f, label = "separationFill")
    LaunchedEffect(state.error) {
        if (state.error) Toast.makeText(context, "分离处理超时或不可用，已恢复原声", Toast.LENGTH_SHORT).show()
    }

    LaunchedEffect(interactive) {
        if (!interactive) { menu = false; modes = false }
    }
    val root = if (interactive) modifier else modifier.clearAndSetSemantics { }
    Row(root.fillMaxWidth().padding(horizontal = 1.dp), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom) {
        Box {
            Box(Modifier.size(36.dp).meloXGlassSurface(shape,
                surfaceColor = if (lit) Color.White.copy(alpha = .48f) else Color.White.copy(alpha = .13f))
                .clip(shape).semantics { contentDescription = "译文与音译"; selected = lit }
                .combinedClickable(enabled = interactive && available != 0, onLongClickLabel = "选择辅助歌词",
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        interact()
                        menu = true
                    }) {
                    save(captionToggle(current, available, MeloXSettingsPreferences.int(context, "lyrics_last_captions", 1)))
                }, contentAlignment = Alignment.Center) {
                CaptionIcon(if (lit) Color.Black.copy(alpha = .68f) else Color.White.copy(alpha = if (available == 0) .4f else .86f))
            }
            if (interactive && menu) {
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
        Box {
            Box(Modifier.width(36.dp).height(height).meloXGlassSurface(shape, surfaceColor = Color.White.copy(alpha = .15f))
                .clip(shape).semantics {
                    contentDescription = "伴奏与人声分离"
                    stateDescription = if (state.enabled) "$label ${((1f - state.ratio) * 100).toInt()}%" else "关闭"
                    setProgress { Separation.adjust(1f - it); Separation.finish(0f); rememberChoice(); true }
                    progressBarRangeInfo = ProgressBarRangeInfo(if (state.enabled) 1f - state.ratio else 0f, 0f..1f)
                }.pointerInput(mediaId, interactive) {
                    if (!interactive) return@pointerInput
                    var start = 0f
                    var value = 0f
                    detectVerticalDragGestures(
                        onDragStart = {
                            currentInteract()
                            start = Separation.state.value.ratio
                            value = if (Separation.state.value.enabled) start else 1f
                        },
                        onDragEnd = { Separation.finish(start); rememberChoice() },
                        onDragCancel = { Separation.finish(start); rememberChoice() },
                    ) { change, delta ->
                        change.consume()
                        value = (value + delta / 96.dp.toPx()).coerceIn(0f, 1f)
                        Separation.adjust(value)
                        currentInteract()
                    }
                }.combinedClickable(enabled = interactive, onLongClickLabel = "切换人声与伴奏", onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    interact()
                    modes = true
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
                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                    SingIcon(if (fill > .23f) Color.Black.copy(alpha = .72f) else Color.White.copy(alpha = .82f))
                }
            }
            if (interactive && modes) {
                val dy = with(androidx.compose.ui.platform.LocalDensity.current) { (-158).dp.roundToPx() }
                Popup(alignment = Alignment.TopEnd, offset = androidx.compose.ui.unit.IntOffset(0, dy),
                    onDismissRequest = { modes = false }, properties = PopupProperties(focusable = true)) {
                    Column(Modifier.width(160.dp).meloXGlassSurface(RoundedCornerShape(22.dp),
                        surfaceColor = Color(0xDE242428)).padding(5.dp)) {
                        listOf("原声" to null, "纯伴奏" to VocalSeparationMode.ACCOMPANIMENT,
                            "纯人声" to VocalSeparationMode.VOCALS).forEach { (title, mode) ->
                            val checked = if (state.enabled) mode == state.mode else mode == null
                            Row(Modifier.fillMaxWidth().height(46.dp).clip(shape).clickable {
                                interact()
                                if (mode != null && !VocalSepModels.modelFile(context).isFile) {
                                    Toast.makeText(context, "未安装 AI 模型，使用立体声中心分离", Toast.LENGTH_SHORT).show()
                                }
                                Separation.choose(mode)
                                rememberChoice()
                                modes = false
                            }.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(title, color = Color.White, fontSize = 16.sp)
                                if (checked) MeloXSymbolIcon(MeloXSymbol.Check, Modifier.size(18.dp), Color.White)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CaptionIcon(tint: Color) {
    Spacer(Modifier.size(23.dp).drawWithCache {
        val pen = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = tint.toArgb(); strokeWidth = 1.4f; strokeJoin = android.graphics.Paint.Join.ROUND
            isFakeBoldText = true; textSize = 8.4f
        }
        val tail = android.graphics.Path().apply { moveTo(3f,13f); lineTo(3f,17f); lineTo(7f,13f) }
        val front = android.graphics.Path().apply {
            addRoundRect(10f,8f,23f,19f,2.4f,2.4f,android.graphics.Path.Direction.CW)
            moveTo(17f,18f); lineTo(21f,22f); lineTo(21f,18f); close()
        }
        val glyph = android.graphics.Path()
        pen.getTextPath("文",0,1,12.3f,16.6f,glyph)
        front.op(glyph,android.graphics.Path.Op.DIFFERENCE)
        onDrawBehind {
            val canvas = drawContext.canvas.nativeCanvas
            val save = canvas.save()
            canvas.scale(size.width / 24f, size.height / 24f)
            pen.style = android.graphics.Paint.Style.STROKE
            canvas.drawRoundRect(1f,3f,14f,13f,2f,2f,pen)
            canvas.drawPath(tail,pen)
            pen.style = android.graphics.Paint.Style.FILL
            canvas.drawText("A",3.8f,11.2f,pen)
            canvas.drawPath(front,pen)
            canvas.restoreToCount(save)
        }
    })
}

@Composable
private fun SingIcon(tint: Color) {
    Canvas(Modifier.size(23.dp)) {
        val u = size.width / 24f
        fun p(x: Float, y: Float) = androidx.compose.ui.geometry.Offset(x*u,y*u)
        drawCircle(tint, 3.8f*u, p(17.8f,6f))
        val handle = androidx.compose.ui.graphics.Path().apply {
            moveTo(12.8f*u,7.6f*u); lineTo(16.2f*u,11f*u); lineTo(4f*u,21f*u); lineTo(2.8f*u,19.8f*u); close()
        }
        drawPath(handle,tint,style = androidx.compose.ui.graphics.drawscope.Stroke(1.35f*u))
        drawLine(tint,p(3.4f,20.4f),p(1.6f,22.2f),1.2f*u)
        for ((x,y,r) in listOf(Triple(5f,6f,3f),Triple(19f,17f,2.8f),Triple(11f,20f,1.6f))) {
            val star = androidx.compose.ui.graphics.Path()
            for (i in 0..7) {
                val a = i * kotlin.math.PI / 4
                val d = if (i % 2 == 0) r else r * .34f
                val point = p(x + kotlin.math.cos(a).toFloat()*d, y + kotlin.math.sin(a).toFloat()*d)
                if (i == 0) star.moveTo(point.x,point.y) else star.lineTo(point.x,point.y)
            }
            star.close(); drawPath(star,tint)
        }
    }
}
