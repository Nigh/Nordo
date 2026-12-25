package io.github.nigh.nordo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.*

private val shortcuts = listOf(
    listOf(R.string.day, R.string.important, R.string.planned),
    listOf(R.string.all_tasks, R.string.overdue, R.string.completed),
)
private val extra = listOf(R.string.not_todo, R.string.untagged, R.string.suggestions)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MainMenu(
    tags: List<Item>, selected: String?, view: Int, account: String, canCreate: Boolean,
    open: (String?, Int) -> Unit, create: () -> Unit, settings: () -> Unit,
) {
    var more by remember { mutableStateOf(false) }
    fun choose(id: Int) {
        more = false
        open(null, id)
    }
    @Composable fun views() {
        Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in shortcuts) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (id in row) {
                    val active = selected == null && view == id
                    Surface(
                        onClick = { choose(id) },
                        modifier = Modifier.weight(1f).heightIn(min = 64.dp).semantics { this.selected = active },
                        shape = MaterialTheme.shapes.medium,
                        color = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
                    ) {
                        Column(Modifier.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
                            ViewIcon(id)
                            Text(stringResource(id), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
            TextButton({ more = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.more_views))
            }
        }
    }
    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            val compact = maxHeight < 420.dp || LocalDensity.current.fontScale > 1.3f
            Column(Modifier.widthIn(max = 600.dp).fillMaxSize().padding(horizontal = 10.dp)) {
                val state = rememberLazyListState()
                LaunchedEffect(compact, tags.size) {
                    if (compact) state.scrollToItem(tags.size + 3)
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("menuTags"), state) {
                    item { Text(stringResource(R.string.tags), Modifier.padding(12.dp)) }
                    items(tags.sortedBy { it.group }, key = { it.id }) { tag ->
                        NavigationDrawerItem(
                            { Text((tag.group.takeIf { it.isNotBlank() }?.plus(" / ") ?: "") + tag.title) },
                            selected == tag.id, { open(tag.id, view) },
                            icon = { Text(tag.icon.ifBlank { "#" }, color = accent(view, tag)) },
                        )
                    }
                    item {
                        TextButton(create, enabled = canCreate) { Text("＋ " + stringResource(R.string.new_tag)) }
                    }
                    if (compact) item { views() }
                }
                if (!compact) views()
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(onClick = settings, shape = CircleShape, color = MaterialTheme.colorScheme.primary) {
                        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Text(account.take(1).uppercase()) }
                    }
                    TextButton(settings, Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(account, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                            Text("Nordo", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Tool("⚙", R.string.settings, settings)
                }
            }
        }
    }
    if (more) ModalBottomSheet(onDismissRequest = { more = false }) {
        for (id in extra) NavigationDrawerItem(
            { Text(stringResource(id)) }, selected == null && view == id, { choose(id) },
        )
    }
}

@Composable
private fun ViewIcon(id: Int) {
    val color = LocalContentColor.current
    Canvas(Modifier.size(20.dp)) {
        scale(size.width / 20f, pivot = Offset.Zero) {
            val stroke = Stroke(1.6f)
            fun line(x: Int, y: Int, a: Int, b: Int) = drawLine(color,
                Offset(x.toFloat(), y.toFloat()), Offset(a.toFloat(), b.toFloat()), stroke.width)
            when (id) {
                R.string.day -> {
                    drawCircle(color, 4f, Offset(10f, 10f), style = stroke)
                    repeat(8) {
                        val angle = it * PI / 4
                        val ray = Offset(cos(angle).toFloat(), sin(angle).toFloat())
                        val origin = Offset(10f, 10f)
                        drawLine(color, origin + ray * 6f, origin + ray * 9f, stroke.width)
                    }
                }
                R.string.important -> drawPath(Path().apply {
                    moveTo(10f, 1.5f); lineTo(13f, 7f); lineTo(19f, 8f); lineTo(14.5f, 12f)
                    lineTo(15.5f, 18f); lineTo(10f, 15f); lineTo(4.5f, 18f); lineTo(5.5f, 12f)
                    lineTo(1f, 8f); lineTo(7f, 7f); close()
                }, color, style = stroke)
                R.string.planned -> {
                    drawRoundRect(color, Offset(2f, 4f), Size(16f, 14f), CornerRadius(2f), style = stroke)
                    line(2, 8, 18, 8); line(6, 1, 6, 6); line(14, 1, 14, 6)
                }
                R.string.all_tasks -> for (y in 4..16 step 6) { line(1, y, 4, y); line(7, y, 19, y) }
                R.string.overdue -> {
                    drawCircle(color, 8f, Offset(10f, 10f), style = stroke)
                    line(10, 5, 10, 10); line(10, 10, 14, 12)
                }
                R.string.completed -> { line(2, 10, 8, 16); line(7, 16, 18, 4) }
            }
        }
    }
}
