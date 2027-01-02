package io.nekohasekai.sagernet.ui.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

internal class RowDrag(private val list: LazyListState) {
    var key by mutableStateOf<Any?>(null)
        private set
    private var top by mutableFloatStateOf(0f)
    private var dragStartTop by mutableFloatStateOf(0f)
    private var dragSize by mutableIntStateOf(0)
    private var settling = false
    private var finishing = false
    private var orderSaved = false

    fun item(id: Any): Modifier {
        if (key != id) return Modifier
        val row = list.layoutInfo.visibleItemsInfo.find { it.key == id }
        return Modifier.zIndex(2f).graphicsLayer {
            // Keep the active row at the finger while the list itself scrolls.
            translationY = if (row == null) 0f else top - row.offset
            alpha = 0.92f
            shadowElevation = 10f
        }
    }

    @Composable
    fun gesture(
        enabled: Boolean,
        move: (Int, Int) -> Boolean,
        commit: () -> Unit,
        rowKey: Any? = null,
        keyAt: (Int) -> Any?
    ): Modifier {
        val reorder by rememberUpdatedState(move)
        val save by rememberUpdatedState(commit)
        val allowed by rememberUpdatedState(keyAt)
        if (!enabled) return Modifier

        LaunchedEffect(key) {
            val id = key ?: return@LaunchedEffect
            if (rowKey != null && rowKey != id) return@LaunchedEffect
            var previousFrame = 0L
            while (true) {
                val frame = withFrameNanos { it }
                val frameSeconds = if (previousFrame == 0L) {
                    1f / 60f
                } else {
                    ((frame - previousFrame) / 1_000_000_000f).coerceIn(0f, 0.05f)
                }
                previousFrame = frame
                if (settling || finishing || key != id) continue

                val info = list.layoutInfo
                val row = info.visibleItemsInfo.find { it.key == id }
                // Wait for LazyColumn to measure the move before accepting another one.
                if (row == null || allowed(row.index) != id) continue
                dragSize = row.size
                val center = top + dragSize / 2f
                val target = info.visibleItemsInfo.lastOrNull {
                    it.index > row.index && center >= it.offset + it.size / 2f
                } ?: info.visibleItemsInfo.firstOrNull {
                    it.index < row.index && center <= it.offset + it.size / 2f
                }
                if (target != null && allowed(target.index) == target.key &&
                    reorder(row.index, target.index)
                ) {
                    // Moving the first visible key would otherwise pull the viewport with it.
                    if (row.index == list.firstVisibleItemIndex || target.index == list.firstVisibleItemIndex) {
                        list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
                    }
                    continue
                }

                // The trigger band is based on the dragged card itself. The
                // first two card heights use a low speed, then speed increases
                // linearly toward the edge with one fixed maximum.
                val viewportHeight = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
                if (viewportHeight <= 0f || dragSize <= 0) continue
                val edge = (dragSize * 2f).coerceIn(96f, 176f)
                    .coerceAtMost(viewportHeight / 2f)
                val topEdge = info.viewportStartOffset + edge
                val bottomEdge = info.viewportEndOffset - edge
                val scroll = when {
                    top < topEdge && top < dragStartTop - 10f ->
                        -edgeSpeed(topEdge - top, edge) * frameSeconds
                    top + dragSize > bottomEdge && top > dragStartTop + 10f ->
                        edgeSpeed(top + dragSize - bottomEdge, edge) * frameSeconds
                    else -> 0f
                }
                if (scroll != 0f) list.scrollBy(scroll)
            }
        }

        return Modifier.pointerInput(this, rowKey) {
            coroutineScope {
                fun finishWithAnimation() {
                    if (key == null || finishing) return
                    // Start synchronously so the pointer-input finally block
                    // cannot clear the row before settling has registered.
                    launch(start = CoroutineStart.UNDISPATCHED) { settleAndFinish(save) }
                }

                try {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { point ->
                            if (key != null) return@detectDragGesturesAfterLongPress
                            list.layoutInfo.visibleItemsInfo.find {
                                allowed(it.index) == it.key && if (rowKey != null) it.key == rowKey
                                else point.y >= it.offset && point.y < it.offset + it.size
                            }?.let {
                                key = it.key
                                top = it.offset.toFloat()
                                dragStartTop = top
                                dragSize = it.size
                                orderSaved = false
                                settling = false
                                finishing = false
                            }
                        },
                        onDragEnd = ::finishWithAnimation,
                        onDragCancel = ::finishWithAnimation,
                        onDrag = { change, amount ->
                            if (key != null && !settling && !finishing) {
                                change.consume()
                                top = clampTop(top + amount.y)
                            }
                        }
                    )
                } finally {
                    // Pointer input can be cancelled before the child animation starts.
                    // Commit and clear the session here as a last line of defence.
                    val id = key
                    if (id != null && (rowKey == null || id == rowKey) && !finishing) {
                        finishing = true
                        try {
                            saveOnce(save)
                        } finally {
                            clear(id)
                        }
                    }
                }
            }
        }
    }

    private fun edgeSpeed(distance: Float, edge: Float): Float {
        if (edge <= 0f) return 0f
        val x = (distance / edge).coerceIn(0f, 1f)
        // Keep the speed independent of the display refresh rate. These values
        // correspond to 1.2..5 pixels per frame on a 60 Hz display.
        return 72f + x * 228f
    }

    private fun clampTop(value: Float): Float {
        val info = list.layoutInfo
        val minTop = info.viewportStartOffset.toFloat() + 4f
        val maxTop = info.viewportEndOffset.toFloat() - dragSize - 4f
        return if (maxTop > minTop) value.coerceIn(minTop, maxTop) else value
    }

    private suspend fun settleAndFinish(save: () -> Unit) {
        val id = key ?: return
        if (finishing) return
        finishing = true
        settling = true
        try {
            val target = list.layoutInfo.visibleItemsInfo.find { it.key == id }?.offset?.toFloat()
            if (target != null && abs(target - top) > 0.5f) {
                val animation = Animatable(top)
                animation.animateTo(
                    target,
                    animationSpec = tween(150, easing = FastOutSlowInEasing)
                ) { top = value }
            }
        } finally {
            try {
                saveOnce(save)
            } finally {
                clear(id)
            }
        }
    }

    private fun saveOnce(save: () -> Unit) {
        if (orderSaved) return
        orderSaved = true
        save()
    }

    private fun clear(id: Any) {
        if (key != id) return
        key = null
        settling = false
        finishing = false
        dragSize = 0
    }
}

@Composable
internal fun BoxScope.FastScroll(list: LazyListState, count: Int) {
    if (count < 30) return
    val scope = rememberCoroutineScope()
    val thumb = with(LocalDensity.current) { 44.dp.toPx() }
    Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(18.dp)
        .padding(vertical = 12.dp).pointerInput(list, count) {
            detectVerticalDragGestures { change, _ ->
                change.consume()
                val fraction = (change.position.y / size.height).coerceIn(0f, 1f)
                scope.launch { list.scrollToItem((fraction * (count - 1)).roundToInt()) }
            }
        }) {
        Box(Modifier.align(Alignment.TopEnd).offset {
            val info = list.layoutInfo
            val range = (count - info.visibleItemsInfo.size).coerceAtLeast(1)
            val fraction = (list.firstVisibleItemIndex.toFloat() / range).coerceIn(0f, 1f)
            IntOffset(0, ((info.viewportSize.height - thumb - 24.dp.toPx()) * fraction).roundToInt())
        }.size(5.dp, 44.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
    }
}
