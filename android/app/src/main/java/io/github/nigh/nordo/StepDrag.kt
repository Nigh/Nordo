package io.github.nigh.nordo

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex

internal class StepDrag(private val scroll: ScrollState) {
    private val rows = mutableMapOf<String, Rect>()
    private var window = Rect.Zero
    val viewport = Modifier.onGloballyPositioned { window = it.boundsInWindow() }
    private var source by mutableStateOf<String?>(null)
    private var target by mutableStateOf<String?>(null)
    private var after by mutableStateOf(false)
    private var pointer = Offset.Zero
    private var startPointerY by mutableFloatStateOf(0f)
    private var startScroll by mutableIntStateOf(0)
    private var speed by mutableFloatStateOf(0f)

    fun cancel(): Boolean {
        if (source == null) return false
        source = null
        target = null
        speed = 0f
        return true
    }

    private fun locate(steps: List<Step>, edge: Float) {
        if (pointer !in window) {
            target = null
            speed = 0f
            return
        }
        for (step in steps) {
            val bounds = rows[step.id] ?: continue
            if (pointer in bounds) {
                target = step.id
                after = pointer.y >= bounds.center.y
                speed = when {
                    pointer.y < window.top + edge && step != steps.first() -> -edge / 6
                    pointer.y > window.bottom - edge && step != steps.last() -> edge / 6
                    else -> 0f
                }
                return
            }
        }
        target = null
        speed = 0f
    }

    private fun siblingShift(steps: List<Step>, index: Int): Float {
        val fromId = source ?: return 0f
        val toId = target ?: return 0f
        val from = steps.indexOfFirst { it.id == fromId }
        val hit = steps.indexOfFirst { it.id == toId }
        if (from < 0 || hit < 0 || index == from) return 0f
        val slot = hit + if (after) 1 else 0
        val dest = if (slot > from) slot - 1 else slot
        val h = rows[fromId]?.height ?: 56f
        return when {
            from < dest && index in (from + 1)..dest -> -h
            from > dest && index in dest until from -> h
            else -> 0f
        }
    }

    @Composable
    fun Rows(steps: List<Step>, change: (List<Step>) -> Unit, content: @Composable RowScope.(Step) -> Unit) {
        val surface = MaterialTheme.colorScheme.surface
        val edge = with(androidx.compose.ui.platform.LocalDensity.current) { 48.dp.toPx() }
        LaunchedEffect(speed, steps) {
            while (speed != 0f) {
                withFrameNanos { }
                if (source == null) break
                locate(steps, edge)
                if (speed == 0f || scroll.scrollBy(speed) == 0f) break
            }
        }
        Column {
            steps.forEachIndexed { index, step ->
                key(step.id) {
                    DisposableEffect(step.id) { onDispose { rows.remove(step.id) } }
                    val lifted = source == step.id
                    val scale by animateFloatAsState(
                        if (lifted) 1.03f else 1f,
                        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
                        label = "stepScale",
                    )
                    val elevation by animateDpAsState(
                        if (lifted) 8.dp else 0.dp,
                        spring(stiffness = Spring.StiffnessMediumLow),
                        label = "stepElevation",
                    )
                    val shift by animateFloatAsState(
                        if (lifted || source == null) 0f else siblingShift(steps, index),
                        spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMedium),
                        label = "stepShift",
                    )
                    val offsetY = if (lifted) (pointer.y - startPointerY) + (scroll.value - startScroll) else shift
                    Row(
                        Modifier.fillMaxWidth()
                            .onGloballyPositioned {
                                // Unclipped bounds keep the midpoint stable at viewport edges.
                                rows[step.id] = Rect(it.positionInWindow(), it.size.toSize())
                            }
                            .zIndex(if (lifted) 10f else 0f)
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                shadowElevation = elevation.toPx()
                                shape = RoundedCornerShape(8.dp)
                                alpha = if (lifted) 0.94f else 1f
                                translationY = offsetY
                            }
                            .then(if (lifted) Modifier.background(surface, RoundedCornerShape(8.dp)) else Modifier)
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (steps.size > 1) Handle(steps, index, change)
                        content(step)
                    }
                }
            }
        }
    }

    @Composable
    private fun Handle(steps: List<Step>, index: Int, change: (List<Step>) -> Unit) {
        val step = steps[index]
        val haptic = LocalHapticFeedback.current
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        val label = stringResource(R.string.reorder) + " " + step.title
        val up = stringResource(R.string.sort_up)
        val down = stringResource(R.string.sort_down)
        val coordinates = remember { mutableStateOf<LayoutCoordinates?>(null) }
        fun move(to: Int): Boolean {
            if (to == index) return false
            change(steps.toMutableList().apply { add(to, removeAt(index)) })
            return true
        }
        Canvas(
            Modifier.size(48.dp)
                .semantics {
                    contentDescription = label
                    customActions = buildList {
                        if (index > 0) add(CustomAccessibilityAction(up) { move(index - 1) })
                        if (index < steps.lastIndex) add(CustomAccessibilityAction(down) { move(index + 1) })
                    }
                }
                .onGloballyPositioned { coordinates.value = it }
                .pointerInput(steps) {
                    try {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                val pos = coordinates.value!!.localToWindow(it)
                                pointer = pos
                                startPointerY = pos.y
                                startScroll = scroll.value
                                source = step.id
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            },
                            onDragCancel = { cancel() },
                            onDragEnd = {
                                if (source == step.id) {
                                    locate(steps, 48.dp.toPx())
                                    val hit = steps.indexOfFirst { it.id == target }
                                    if (hit >= 0 && hit != index) {
                                        val slot = if (after) hit + 1 else hit
                                        move(if (slot > index) slot - 1 else slot)
                                    }
                                    cancel()
                                }
                            },
                        ) { event, _ ->
                            event.consume()
                            if (source == step.id) {
                                pointer = coordinates.value!!.localToWindow(event.position)
                                locate(steps, 48.dp.toPx())
                            }
                        }
                    } finally {
                        if (source == step.id) cancel()
                    }
                }
        ) {
            val gap = 6.dp.toPx()
            for (x in 0..1) for (y in -1..1) {
                drawCircle(color, 1.75.dp.toPx(), center + Offset((x - .5f) * gap, y * gap))
            }
        }
    }
}
