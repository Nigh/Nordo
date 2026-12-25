package io.github.nigh.nordo

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import java.time.*

@Composable
fun DetailPage(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
) {
    Dialog(onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.safeDrawingPadding().imePadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    dismissButton()
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        ProvideTextStyle(MaterialTheme.typography.titleMedium) { title() }
                    }
                    confirmButton()
                }
                HorizontalDivider()
                Box(Modifier.padding(horizontal = 20.dp).weight(1f)) { text() }
            }
        }
    }
}

@Composable
fun Tool(symbol: String, label: Int, action: () -> Unit) {
    val description = stringResource(label)
    IconButton(action, Modifier.semantics { contentDescription = description }) {
        val icon =
            when (symbol) {
                "search" -> Icons.Default.Search
                "calendar" -> Icons.Default.DateRange
                "⚙" -> Icons.Default.Settings
                "☰" -> Icons.Default.Menu
                "×" -> Icons.Default.Close
                "•••" -> Icons.Default.MoreVert
                else -> null
            }
        if (icon == null) Text(symbol, fontSize = 23.sp) else Icon(icon, null)
    }
}

fun accent(view: Int, list: Item?): Color {
    if (list != null)
        return runCatching { Color(android.graphics.Color.parseColor(list.color)) }
            .getOrDefault(Color(0xff365eaa))
    return when (view) {
        R.string.important -> Color(0xff963e63)
        R.string.planned -> Color(0xff176858)
        R.string.overdue -> Color(0xff9b4637)
        else -> Color(0xff325593)
    }
}

@Composable
fun Landscape(tint: Color, day: Boolean) {
    val night = isSystemInDarkTheme()
    val base = if (tint.luminance() > .24f) lerp(tint, Color.Black, .48f) else tint
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        drawRect(
            Brush.verticalGradient(
                listOf(
                    lerp(base, Color.Black, if (night) .66f else .18f),
                    lerp(base, Color.White, if (night) .05f else if (day) .4f else .13f),
                    if (day && !night) Color(0xffffcca9) else base,
                )
            )
        )
        if (day) {
            drawCircle(Color(0xffffe6bc), w * .092f, Offset(w * .74f, h * .57f))
            repeat(4) { i ->
                val path = Path()
                path.moveTo(0f, h)
                for (x in 0..90) {
                    val y =
                        .62f +
                            i * .078f +
                            .05f * kotlin.math.sin(x * .067f + i * 2) +
                            .018f * kotlin.math.cos(x * .18f + i) +
                            .004f * kotlin.math.sin(x * 1.3f)
                    path.lineTo(w * x / 90, h * y)
                }
                path.lineTo(w, h)
                path.close()
                drawPath(path, lerp(tint, Color(0xff081533), i * .24f), alpha = .48f + i * .14f)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun TaskCard(
    t: Item,
    tags: List<Item>,
    tagId: String?,
    today: String,
    open: () -> Unit,
    modifier: Modifier,
    dragging: Boolean,
    write: (Item, String) -> Unit,
) {
    val swipe =
        rememberSwipeToDismissBoxState(
            confirmValueChange = {
                when (it) {
                    SwipeToDismissBoxValue.StartToEnd -> write(t.copy(myDayDate = today), "patch")
                    SwipeToDismissBoxValue.EndToStart -> write(t, "delete")
                    else -> Unit
                }
                false
            }
        )
    SwipeToDismissBox(
        state = swipe,
        enableDismissFromEndToStart = !dragging,
        enableDismissFromStartToEnd = !dragging && t.recurrence == null,
        modifier = modifier.clip(RoundedCornerShape(7.dp)),
        backgroundContent = {
            val remove = swipe.dismissDirection == SwipeToDismissBoxValue.EndToStart
            Box(
                Modifier.fillMaxSize()
                    .background(if (remove) Color(0xffb02e42) else Color(0xff205d98))
                    .padding(horizontal = 16.dp),
                contentAlignment = if (remove) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Text(
                    stringResource(if (remove) R.string.delete_task else R.string.day),
                    color = Color.White,
                )
            }
        },
    ) {
        Surface {
            Row(
                Modifier.fillMaxWidth()
                    .clickable(enabled = !dragging, onClick = open)
                    .padding(horizontal = 4.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (tagId != null && tagId !in t.tagIds) Spacer(Modifier.width(16.dp))
                else {
                    val fill by
                        animateColorAsState(
                            if (t.completed) MaterialTheme.colorScheme.primary
                            else Color.Transparent,
                            label = "completion",
                        )
                    val label = stringResource(R.string.done)
                    IconToggleButton(
                        t.completed,
                        { write(t, if (it) "complete" else "reopen") },
                        Modifier.semantics { contentDescription = label },
                        enabled = !t.notToDo,
                    ) {
                        Box(
                            Modifier.size(22.dp)
                                .background(fill, CircleShape)
                                .border(
                                    1.5.dp,
                                    if (t.completed) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outline,
                                    CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (t.completed)
                                Text(
                                    "✓",
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    fontSize = 14.sp,
                                    lineHeight = 16.sp,
                                )
                        }
                    }
                }
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(
                        t.title,
                        style = MaterialTheme.typography.bodyLarge,
                        textDecoration = if (t.completed) TextDecoration.LineThrough else null,
                        color =
                            if (t.completed) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.onSurface,
                    )
                    if (tagId != null)
                        t.steps
                            .filter { tagId in it.tagIds }
                            .forEach { child ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        child.completed,
                                        { done ->
                                            write(
                                                t.copy(
                                                    steps =
                                                        t.steps.map {
                                                            if (it.id == child.id)
                                                                it.copy(completed = done)
                                                            else it
                                                        }
                                                ),
                                                "patch",
                                            )
                                        },
                                    )
                                    Text(
                                        "↳ " + child.title,
                                        color = MaterialTheme.colorScheme.primary,
                                        style = MaterialTheme.typography.bodyMedium,
                                        textDecoration =
                                            if (child.completed) TextDecoration.LineThrough
                                            else null,
                                    )
                                }
                            }
                    val names = tags.filter { it.id in t.tagIds }
                    if (names.isNotEmpty())
                        Text(
                            names.take(2).joinToString("  ") { "#" + it.title } +
                                (if (names.size > 2) " +" + (names.size - 2) else ""),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    val meta =
                        listOfNotNull(
                                if (t.notToDo) stringResource(R.string.not_todo)
                                else if (t.doing) stringResource(R.string.doing)
                                else if (t.inMyDay(today)) "☀ " + stringResource(R.string.day)
                                else null,
                                if (t.steps.isNotEmpty())
                                    "✓ ${t.steps.count{it.completed}}/${t.steps.size}"
                                else null,
                                t.dueDate?.let {
                                    (if (t.recurrence != null) stringResource(R.string.scheduled_for) + " " else "") +
                                        it + " " + (t.dueTime ?: "")
                                },
                                t.completionInstant?.let {
                                    stringResource(R.string.completed_on) + " " +
                                        it.atZone(ZoneId.systemDefault()).toLocalDate()
                                },
                                if (t.reminder != null) "◷ " + stringResource(R.string.reminder)
                                else null,
                                if (t.recurrence != null) "↻" else null,
                                if (t.notes.isNotBlank()) "≡" else null,
                            )
                            .joinToString("  ·  ")
                    if (meta.isNotEmpty())
                        Text(
                            meta,
                            style = MaterialTheme.typography.bodySmall,
                            color =
                                if (!t.completed && (t.dueDate ?: today) < today)
                                    MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                }
                val star = stringResource(R.string.important)
                IconToggleButton(
                    t.important,
                    { write(t.copy(important = it), "patch") },
                    Modifier.semantics { contentDescription = star },
                ) {
                    Text(
                        if (t.important) "★" else "☆",
                        fontSize = 26.sp,
                        color =
                            if (t.important) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outline,
                    )
                }
            }
        }
    }
}

@Composable
internal fun HistoryHeader(title: String, count: Int, expanded: Boolean, toggle: () -> Unit) {
    val description = stringResource(if (expanded) R.string.expanded_state else R.string.collapsed_state)
    val angle by animateFloatAsState(if (expanded) 180f else 0f, tween(150), label = "history")
    Surface(
        onClick = toggle,
        modifier = Modifier.semantics { stateDescription = description },
        shape = RoundedCornerShape(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.history) + " · $count", style = MaterialTheme.typography.labelLarge)
            Icon(Icons.Default.KeyboardArrowDown, null, Modifier.rotate(angle))
        }
    }
}

@Composable
internal fun HistoryEntry(t: Item, open: () -> Unit, toggle: (String) -> Unit) {
    val date = t.dueDate ?: stringResource(R.string.unscheduled)
    val scheduled = stringResource(R.string.scheduled_for) + " " + date
    val done = stringResource(R.string.done) + " " + t.title + " " + date
    Row(
        Modifier.padding(start = 24.dp).fillMaxWidth().height(IntrinsicSize.Min)
            .background(MaterialTheme.colorScheme.surfaceContainerLow),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(2.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outline))
        Spacer(Modifier.width(12.dp))
        Checkbox(
            checked = t.completed,
            onCheckedChange = { toggle(if (it) "complete" else "reopen") },
            modifier = Modifier.size(48.dp).semantics { contentDescription = done },
            enabled = !t.notToDo,
        )
        Column(
            Modifier.weight(1f).heightIn(min = 48.dp).clickable(onClick = open)
                .semantics { contentDescription = t.title + " " + scheduled }
                .padding(vertical = 8.dp, horizontal = 4.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(scheduled, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            t.completionInstant?.let {
                Text(
                    stringResource(R.string.completed_on) + " " + it.atZone(ZoneId.systemDefault()).toLocalDate(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

fun chooseDate(context: Context, value: String?, apply: (String) -> Unit) {
    val d = runCatching { LocalDate.parse(value) }.getOrDefault(LocalDate.now())
    android.app
        .DatePickerDialog(
            context,
            { _, y, m, day -> apply(LocalDate.of(y, m + 1, day).toString()) },
            d.year,
            d.monthValue - 1,
            d.dayOfMonth,
        )
        .show()
}

fun chooseTime(context: Context, value: String?, apply: (String) -> Unit) {
    val t = runCatching { LocalTime.parse(value) }.getOrDefault(LocalTime.now())
    android.app
        .TimePickerDialog(
            context,
            { _, h, m -> apply(LocalTime.of(h, m).toString()) },
            t.hour,
            t.minute,
            android.text.format.DateFormat.is24HourFormat(context),
        )
        .show()
}
