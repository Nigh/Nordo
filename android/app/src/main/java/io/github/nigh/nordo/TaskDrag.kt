package io.github.nigh.nordo

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal data class TaskDrop(val from: String, val to: String, val after: Boolean)

internal class TaskDrag {
    var source by mutableStateOf<String?>(null)
    var drop by mutableStateOf<TaskDrop?>(null)
    private var preview by mutableStateOf<TaskDrop?>(null)
    private var dragOffsetY by mutableFloatStateOf(0f)
    private var draggedHeight by mutableFloatStateOf(0f)
    private var initial: List<Item> = emptyList()
    private var initialLimit = 0

    private fun start(id: String, height: Float, page: Pair<Int, List<Item>>) {
        source = id
        draggedHeight = height
        dragOffsetY = 0f
        initial = page.second
        initialLimit = page.first
    }

    // Switching a paged query to an unlimited one may only extend its original prefix.
    fun unchanged(tasks: List<Item>): Boolean = initial == tasks ||
        (initial.size == initialLimit && tasks.size > initial.size && tasks.subList(0, initial.size) == initial)

    fun cancel() {
        source = null
        preview = null
        dragOffsetY = 0f
        draggedHeight = 0f
        initial = emptyList()
        drop = null
    }

    private fun siblingShift(id: String, ids: List<String>): Float {
        val fromId = source ?: return 0f
        val target = preview ?: return 0f
        if (id == fromId) return 0f
        val from = ids.indexOf(fromId)
        val toIdx = ids.indexOf(target.to)
        val idx = ids.indexOf(id)
        if (from < 0 || toIdx < 0 || idx < 0) return 0f
        val slot = toIdx + if (target.after) 1 else 0
        val destination = slot - if (slot > from) 1 else 0
        val gap = draggedHeight + 12f
        return when {
            from < destination && idx in (from + 1)..destination -> -gap
            from > destination && idx in destination until from -> gap
            else -> 0f
        }
    }

    @Composable
    fun row(id: String, ids: List<String>?, page: Pair<Int, List<Item>>): Modifier {
        if (ids == null) return Modifier
        val up = stringResource(R.string.sort_up)
        val down = stringResource(R.string.sort_down)
        val index = ids.indexOf(id)
        fun move(by: Int): Boolean {
            start(id, 0f, page)
            drop = TaskDrop(id, ids[index + by], by > 0)
            source = null
            return true
        }
        val lifted = source == id
        val scale by animateFloatAsState(
            targetValue = if (lifted) 1.03f else 1f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
            label = "dragScale",
        )
        val elevation by animateDpAsState(
            targetValue = if (lifted) 14.dp else 0.dp,
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            label = "dragElevation",
        )
        val alpha by animateFloatAsState(
            targetValue = if (lifted) 0.95f else 1f,
            animationSpec = spring(stiffness = Spring.StiffnessMedium),
            label = "dragAlpha",
        )
        val targetShift = if (lifted || source !in ids) 0f else siblingShift(id, ids)
        val animatedShift by animateFloatAsState(
            targetValue = targetShift,
            animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMedium),
            label = "dragShift",
        )
        return Modifier.semantics {
            customActions = buildList {
                if (index > 0) add(CustomAccessibilityAction(up) { move(-1) })
                if (index < ids.lastIndex) add(CustomAccessibilityAction(down) { move(1) })
            }
        }.zIndex(if (lifted) 10f else 0f).graphicsLayer {
            this.alpha = alpha
            scaleX = scale
            scaleY = scale
            shadowElevation = elevation.toPx()
            shape = RoundedCornerShape(10.dp)
            translationY = if (lifted) dragOffsetY else animatedShift
        }
    }

    @Composable
    fun gestures(state: LazyListState, sections: TaskSections, page: Pair<Int, List<Item>>, tagged: Boolean): Modifier {
        if (sections.segments.isEmpty()) return Modifier
        val latest by rememberUpdatedState(sections.segments)
        val data by rememberUpdatedState(page)
        val haptics = LocalHapticFeedback.current
        return Modifier.pointerInput(this, state) {
            val edge = 48.dp.toPx()
            val inset = 52.dp.toPx()
            var point = Offset.Zero
            var scrolling: Job? = null
            fun hit() = state.layoutInfo.visibleItemsInfo.firstOrNull {
                point.y >= it.offset && point.y < it.offset + it.size
            }
            fun update(): Float {
                val from = source ?: return 0f
                val item = hit()
                val to = item?.key as? String
                val ids = latest[from]
                if (ids == null || item == null || to == null || latest[to] !== ids ||
                    point.x !in 0f..size.width.toFloat() || point.y !in 0f..size.height.toFloat()) {
                    preview = null
                    return 0f
                }
                preview = TaskDrop(from, to, point.y >= item.offset + item.size / 2f)
                return when {
                    point.y < edge && to != ids.first() -> (point.y - edge) / 5f
                    point.y > size.height - edge && to != ids.last() -> (point.y + edge - size.height) / 5f
                    else -> 0f
                }
            }
            coroutineScope {
                detectDragGesturesAfterLongPress(
                    onDragStart = { pos ->
                        point = pos
                        val item = hit()
                        val id = item?.key as? String
                        if (item != null && id != null && id in latest && pos.x in inset..(size.width - inset) &&
                            (!tagged || pos.x > 104.dp.toPx() || pos.y - item.offset < 27.dp.toPx())) {
                            start(id, item.size.toFloat(), data)
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    },
                    onDrag = { change, dragAmount ->
                        if (source != null) {
                            change.consume()
                            point = change.position
                            dragOffsetY += dragAmount.y
                            if (update() != 0f && scrolling?.isActive != true) scrolling = launch {
                                while (source != null) {
                                    withFrameNanos { }
                                    val dy = update()
                                    if (dy == 0f) break
                                    val consumed = state.scrollBy(dy)
                                    if (consumed == 0f) break
                                    dragOffsetY += consumed
                                }
                            }
                        }
                    },
                    onDragCancel = { scrolling?.cancel(); cancel() },
                    onDragEnd = {
                        scrolling?.cancel()
                        drop = preview
                        if (drop == null) cancel()
                        source = null
                        preview = null
                        dragOffsetY = 0f
                    },
                )
            }
        }
    }
}
