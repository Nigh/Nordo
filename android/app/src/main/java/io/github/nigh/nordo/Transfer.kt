package io.github.nigh.nordo

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.room.withTransaction
import java.time.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.serialization.*
import kotlinx.serialization.json.*

@Serializable
data class Archive(val format: String = "nordo", val version: Int = 1, val items: List<Item>)

fun encodeCsv(items: List<Item>): String {
    fun quote(text: String): String {
        val prefix = if (text.firstOrNull() in listOf('=', '+', '-', '@', '\t', '\r')) "'" else ""
        return "\"" + prefix + text.replace("\"", "\"\"") + "\""
    }
    return "id,title,notes,dueDate,completed,important,listId\r\n" +
        items
            .filter { it.entityType == "task" }
            .joinToString("\r\n") {
                listOf(
                        it.id,
                        it.title,
                        it.notes,
                        it.dueDate ?: "",
                        it.completed.toString(),
                        it.important.toString(),
                        it.listId,
                    )
                    .joinToString(",") { s -> quote(s) }
            }
}

fun decodeCsv(text: String, inbox: String): List<Item> {
    val rows = mutableListOf<List<String>>()
    val row = mutableListOf<String>()
    val field = StringBuilder()
    var quoted = false
    var i = 0
    while (i <= text.length) {
        val ch = text.getOrNull(i++) ?: '\n'
        when {
            ch == '"' && quoted && text.getOrNull(i) == '"' -> {
                field.append('"')
                i++
            }
            ch == '"' -> quoted = !quoted
            quoted -> field.append(ch)
            ch == ',' || ch == '\n' -> {
                row.add(field.toString())
                field.clear()
                if (ch == '\n') {
                    if (row.any { it.isNotEmpty() }) rows.add(row.toList())
                    row.clear()
                }
            }
            ch != '\r' -> field.append(ch)
        }
    }
    require(!quoted && rows.isNotEmpty())
    return rows.drop(1).mapIndexed { i, cols ->
        require(cols.size == rows.first().size)
        val m = rows.first().zip(cols).toMap()
        Item(
            m["id"] ?: derived(inbox, "$i:$cols"),
            m.getValue("title"),
            inbox,
            notes = m["notes"] ?: "",
            completed = m["completed"].toBoolean(),
            important = m["important"].toBoolean(),
            dueDate = m["dueDate"]?.ifBlank { null },
        )
    }
}

fun parseArchive(text: String, inbox: String): List<Item> {
    val data = text.trimStart('\ufeff', ' ', '\r', '\n')
    val items =
        if (data.startsWith("{")) {
            val tree = json.parseToJsonElement(data).jsonObject
            require(
                tree["format"]?.jsonPrimitive?.content == "nordo" &&
                    tree["version"]?.jsonPrimitive?.int == 1
            )
            val rows = json.decodeFromJsonElement<List<Item>>(tree.getValue("items"))
            val prefs = rows.filter { it.entityType == "personal" }.associateBy { it.taskId }
            rows
                .filter { it.entityType != "personal" }
                .map { t ->
                    prefs[t.id]?.let { t.copy(myDayDate = it.myDayDate, reminder = it.reminder) }
                        ?: t
                }
        } else decodeCsv(data, inbox)
    require(items.isNotEmpty() && items.distinctBy { it.id }.size == items.size)
    for (t in items) {
        UUID.fromString(t.id)
        require(t.title.isNotBlank() && t.entityType in listOf("task", "list"))
        t.dueDate?.let { LocalDate.parse(it) }
        t.dueTime?.let {
            LocalTime.parse(it)
            ZoneId.of(t.timeZone)
            require(t.dueDate != null)
        }
        t.reminder?.let { Instant.parse(it) }
        t.recurrence?.next(requireNotNull(t.dueDate), Instant.now())
    }
    return items.filter { it.deletedAt == null }
}

suspend fun Repo.importLocal(items: List<Item>, replace: Boolean = false) {
    require(workspace == "local")
    db.withTransaction {
        val inbox = requireNotNull(store.meta("inbox"))
        if (replace) {
            store.clear()
            store.put(Item(inbox, "Inbox", inbox, "list", inbox = true))
        }
        val lists = items.filter { it.entityType == "list" && !it.inbox }.map { it.id }.toSet()
        for (t in items.sortedBy { it.entityType }) {
            if (!t.inbox && store.get(t.id) == null)
                store.put(t.copy(listId = if (t.listId in lists) t.listId else inbox, version = 0))
        }
    }
    Alarm.schedule(context, this)
    if (Alarm.active(context) == workspace) refreshWidgets(context)
}

@Composable
fun Transfer(repo: Repo, feedback: (Int) -> Unit) {
    val resolver = repo.context.contentResolver
    val scope = rememberCoroutineScope()
    var csv by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<List<Item>?>(null) }
    val save =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/octet-stream")
        ) { uri ->
            if (uri != null)
                scope.launch {
                    runCatching {
                            withContext(Dispatchers.IO) {
                                val items = repo.store.all()
                                val text =
                                    if (csv) encodeCsv(items)
                                    else json.encodeToString(Archive(items = items))
                                requireNotNull(resolver.openOutputStream(uri, "wt"))
                                    .bufferedWriter()
                                    .use { it.write(text) }
                            }
                        }
                        .onFailure { feedback(R.string.failed) }
                }
        }
    val pick =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null)
                scope.launch {
                    runCatching {
                            withContext(Dispatchers.IO) {
                                val text =
                                    requireNotNull(resolver.openInputStream(uri))
                                        .bufferedReader()
                                        .use { it.readText() }
                                parseArchive(text, requireNotNull(repo.store.meta("inbox")))
                            }
                        }
                        .onSuccess { preview = it }
                        .onFailure { feedback(R.string.invalid) }
                }
        }
    TextButton({
        csv = false
        save.launch("nordo.json")
    }) {
        Text(stringResource(R.string.export_data) + " JSON")
    }
    TextButton({
        csv = true
        save.launch("nordo.csv")
    }) {
        Text(stringResource(R.string.export_data) + " CSV")
    }
    if (repo.workspace == "local")
        TextButton({ pick.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.import_data)) }
    preview?.let { rows ->
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text(stringResource(R.string.preview)) },
            text = {
                Text(
                    rows.size.toString() +
                        " · " +
                        stringResource(R.string.skip) +
                        "\n" +
                        rows.take(5).joinToString("\n") { it.title }
                )
            },
            confirmButton = {
                TextButton({
                    scope.launch {
                        runCatching { repo.importLocal(rows) }
                            .onFailure { feedback(R.string.failed) }
                        preview = null
                    }
                }) {
                    Text(stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton({ preview = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}
