package com.lladlam.melox.ui.animation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.toSize

/** 每张卡只持有自己当前的布局。列表复用节点后，旧动画不能再跟着新条目移动。 */
internal class PlaylistArtworkAnchor(val corner: Dp) {
    // 同一个节点在滚动后坐标会改变，刷新图层即可。是否仍在列表中只在挂载/回收时变化。
    private var coordinates by mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy())

    var thumbnail: Painter? = null

    fun position(value: LayoutCoordinates?) {
        coordinates = value
    }

    val attached by derivedStateOf(structuralEqualityPolicy()) { coordinates?.isAttached == true }

    // 在图层更新时取两个角。背景下沉只改图层矩阵，并不一定再次触发布局。
    fun visualBounds(): Rect? {
        val node = coordinates?.takeIf { it.isAttached } ?: return null
        val size = node.size
        return Rect(
            node.localToRoot(Offset.Zero),
            node.localToRoot(Offset(size.width.toFloat(), size.height.toFloat())),
        ).takeIf { it.width > 0f && it.height > 0f }
    }

    fun capture(): PlaylistArtworkSource? {
        val node = coordinates?.takeIf { it.isAttached } ?: return null
        val visual = visualBounds() ?: return null
        return PlaylistArtworkSource(this, Rect(visual.topLeft, node.size.toSize()), visual)
    }
}

@Composable
internal fun rememberPlaylistArtworkAnchor(key: Any?, corner: Dp): PlaylistArtworkAnchor {
    val anchor = remember(key, corner) { PlaylistArtworkAnchor(corner) }
    DisposableEffect(anchor) {
        onDispose {
            anchor.position(null)
            anchor.thumbnail = null
        }
    }
    return anchor
}

/** 点击时的布局尺寸只用于排版。窗口、封面和标题始终共享同一个实时落点。 */
internal class PlaylistArtworkSource(
    val anchor: PlaylistArtworkAnchor,
    val initial: Rect,
    private val initialVisual: Rect,
) {
    var heroMeasured by mutableStateOf(false)
    val current: Rect get() = anchor.visualBounds() ?: initialVisual
    val canHideOriginal: Boolean get() = heroMeasured && anchor.attached

    fun cardBounds(home: Rect, artwork: Rect): Rect {
        val scale = artwork.width / initial.width
        val offset = (home.topLeft - initialVisual.topLeft) * (artwork.width / initialVisual.width)
        return Rect(artwork.topLeft + offset, home.size * scale)
    }
}
