package io.github.nigh.nordo

import android.content.*
import android.os.*
import androidx.activity.*
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.time.*
import kotlinx.coroutines.*

class TasksViewModel(val repo: Repo) : ViewModel() {
    val lists = repo.store.lists()

    fun query(
        view: Int,
        list: String?,
        day: String,
        search: String,
        limit: Int,
    ): kotlinx.coroutines.flow.Flow<List<Item>> {
        val smart = if (search.isNotBlank() || list != null) 0 else view
        val done =
            when (smart) {
                R.string.completed -> true
                R.string.important,
                R.string.planned,
                R.string.suggestions,
                R.string.overdue -> false
                else -> null
            }
        return repo.store.tasks(
            list.takeIf { search.isBlank() },
            day.takeIf { smart == R.string.day },
            done,
            smart == R.string.important,
            smart == R.string.planned || smart == R.string.overdue,
            search.trim(),
            limit,
        )
    }

    override fun onCleared() {
        repo.db.close()
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val prefs = getSharedPreferences("workspaces", 0)
            var active by remember { mutableStateOf(Alarm.active(this)) }
            var dynamic by remember { mutableStateOf(prefs.getBoolean("dynamic", true)) }
            val colors =
                if (Build.VERSION.SDK_INT >= 31 && dynamic) {
                    if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
                } else if (dark) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = colors) {
                key(active) {
                    val model = remember {
                        ViewModelProvider(
                            this,
                            object : ViewModelProvider.Factory {
                                @Suppress("UNCHECKED_CAST")
                                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                                    TasksViewModel(Repo(applicationContext, active)) as T
                            },
                        )[active, TasksViewModel::class.java]
                    }
                    Surface(Modifier.fillMaxSize()) {
                        Home(
                            model,
                            dynamic,
                            {
                                dynamic = it
                                prefs.edit().putBoolean("dynamic", it).apply()
                            },
                            intent,
                            intent.getStringExtra(Intent.EXTRA_TEXT) ?: "",
                            intent.data?.lastPathSegment,
                        ) { id ->
                            getSystemService(android.app.NotificationManager::class.java)
                                .cancelAll()
                            prefs.edit().putString("active", id).apply()
                            active = id
                        }
                    }
                }
            }
        }
    }
}

val smart =
    listOf(
        R.string.day,
        R.string.important,
        R.string.planned,
        R.string.all_tasks,
        R.string.completed,
        R.string.overdue,
    )
val frequencies = listOf("", "daily", "weekdays", "weekly", "monthly", "yearly")
val repeats =
    listOf(
        R.string.none,
        R.string.daily,
        R.string.weekdays,
        R.string.weekly,
        R.string.monthly,
        R.string.yearly,
    )

@Composable
fun Home(
    model: TasksViewModel,
    dynamic: Boolean,
    setDynamic: (Boolean) -> Unit,
    intent: Intent,
    shared: String,
    openId: String?,
    switch: (String) -> Unit,
) {
    val repo = model.repo
    val c = repo.context
    val lists by model.lists.collectAsStateWithLifecycle(emptyList())
    val inbox = lists.firstOrNull { it.inbox }?.id
    val scope = rememberCoroutineScope()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val messages = remember { SnackbarHostState() }
    var view by remember { mutableIntStateOf(R.string.day) }
    var selected by remember { mutableStateOf(intent.getStringExtra("list")) }
    val focus = remember { FocusRequester() }
    var query by remember { mutableStateOf("") }
    var title by remember { mutableStateOf(shared) }
    var edit by remember { mutableStateOf<Item?>(null) }
    var settings by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(ZonedDateTime.now()) }
    val today = now.toLocalDate().toString()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(repo, lifecycle) {
        if (repo.workspace != "local")
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { repo.events() }
                while (isActive) {
                    runCatching { repo.sync() }
                    delay(60000)
                }
            }
    }
    LaunchedEffect(repo) {
        repo.init()
        if (intent.action == "io.github.nigh.nordo.ADD" || shared.isNotBlank()) focus.requestFocus()

        if (openId != null && intent.data?.host == repo.workspace) edit = repo.store.get(openId)
        Alarm.schedule(c, repo)
        refreshWidgets(c)
        while (true) {
            delay(15000)
            now = ZonedDateTime.now()
        }
    }
    fun write(t: Item, op: String = "patch", original: Item? = null) {
        scope.launch {
            try {
                repo.write(t, op, original)
                if (repo.workspace != "local") launch { runCatching { repo.sync() } }
                if (
                    op == "delete" &&
                        messages.showSnackbar(
                            c.getString(R.string.deleted),
                            c.getString(R.string.undo),
                        ) == SnackbarResult.ActionPerformed
                )
                    repo.write(t, "restore")
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                messages.showSnackbar(c.getString(R.string.failed))
            }
        }
    }
    fun label(l: Item) = if (l.inbox) c.getString(R.string.inbox) else l.title
    val list = lists.find { it.id == selected }
    var limit by remember(view, selected, query) { mutableIntStateOf(100) }
    val max =
        if (
            view in listOf(R.string.overdue, R.string.suggestions) && selected == null ||
                query.isNotBlank()
        )
            Int.MAX_VALUE
        else limit
    val tasks by
        remember(view, selected, today, query, max) {
                model.query(view, selected, today, query, max)
            }
            .collectAsStateWithLifecycle(emptyList())
    LaunchedEffect(lists) {
        if (lists.isNotEmpty()) {
            if (selected != null && list == null) {
                selected = null
                view = R.string.day
            }
            edit?.let { if (it.version > 0 && lists.none { l -> l.id == it.listId }) edit = null }
        }
    }
    var selecting by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf(setOf<String>()) }
    var moving by remember { mutableStateOf(false) }
    LaunchedEffect(view, selected, query) {
        chosen = emptySet()
        selecting = false
    }
    BackHandler(selecting) {
        selecting = false
        chosen = emptySet()
    }
    fun select(id: String) {
        chosen = if (id in chosen) chosen - id else chosen + id
    }
    fun batch(op: String, target: String? = null) {
        tasks
            .filter { it.id in chosen }
            .forEach { write(if (target != null) it.copy(listId = target) else it, op) }
        chosen = emptySet()
        selecting = false
    }
    if (moving)
        AlertDialog(
            onDismissRequest = { moving = false },
            title = { Text(stringResource(R.string.choose)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    lists.forEach { l ->
                        TextButton({
                            batch("patch", l.id)
                            moving = false
                        }) {
                            Text(label(l))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton({ moving = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    fun swap(t: Item, other: Item?) {
        if (other != null) {
            write(t.copy(sortKey = other.sortKey))
            write(other.copy(sortKey = t.sortKey))
        }
    }
    val rows =
        remember(tasks, view, query, selected, now) {
            tasks.filter { t ->
                if (query.isNotBlank())
                    (t.title + " " + t.notes + " " + t.steps.joinToString { it.title }).contains(
                        query,
                        true,
                    )
                else if (selected != null) t.listId == selected
                else
                    when (view) {
                        R.string.day -> t.myDayDate == today
                        R.string.important -> t.important && !t.completed
                        R.string.planned -> t.dueDate != null && !t.completed
                        R.string.completed -> t.completed
                        R.string.overdue ->
                            !t.completed &&
                                t.dueDate != null &&
                                (if (t.dueTime == null) t.dueDate < today
                                else
                                    LocalDateTime.parse(t.dueDate + "T" + t.dueTime)
                                        .atZone(ZoneId.of(t.timeZone))
                                        .isBefore(now))
                        R.string.suggestions ->
                            !t.completed &&
                                t.myDayDate != today &&
                                (t.myDayDate == now.minusDays(1).toLocalDate().toString() ||
                                    t.dueDate?.let {
                                        it >= today &&
                                            it <= now.plusDays(7).toLocalDate().toString()
                                    } == true)
                        else -> true
                    }
            }
        }
    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet {
                LazyColumn(Modifier.padding(16.dp)) {
                    item {
                        Text(
                            "Nordo",
                            style = MaterialTheme.typography.headlineMedium,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                    items(smart + R.string.suggestions) { v ->
                        NavigationDrawerItem(
                            { Text(stringResource(v)) },
                            selected == null && view == v,
                            {
                                selected = null
                                view = v
                                query = ""
                                scope.launch { drawer.close() }
                            },
                        )
                    }
                    item { HorizontalDivider(Modifier.padding(vertical = 12.dp)) }
                    items(lists.sortedBy { it.group }) { l ->
                        NavigationDrawerItem(
                            {
                                Text(
                                    listOf(l.group, l.icon, label(l))
                                        .filter { it.isNotBlank() }
                                        .joinToString(" · ")
                                )
                            },
                            selected == l.id,
                            {
                                selected = l.id
                                query = ""
                                scope.launch { drawer.close() }
                            },
                        )
                    }
                    item {
                        TextButton({
                            val id = uid()
                            edit = Item(id, "", id, "list")
                        }) {
                            Text("+ " + stringResource(R.string.new_list))
                        }
                        TextButton({ settings = true }) { Text(stringResource(R.string.settings)) }
                    }
                }
            }
        },
    ) {
        Scaffold(snackbarHost = { SnackbarHost(messages) }) { padding ->
            Column(Modifier.padding(padding).imePadding().padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ scope.launch { drawer.open() } }) {
                        Text(stringResource(R.string.menu))
                    }
                    Text(
                        list?.let { label(it) } ?: stringResource(view),
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton({
                        selecting = !selecting
                        chosen = emptySet()
                    }) {
                        Text(
                            stringResource(
                                if (selecting) R.string.cancel else R.string.select_items
                            )
                        )
                    }
                    if (list != null && !list.inbox) TextButton({ edit = list }) { Text("•••") }
                }
                OutlinedTextField(
                    query,
                    { query = it },
                    Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.search)) },
                    singleLine = true,
                )
                if (selecting)
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton({ batch("complete") }) { Text(stringResource(R.string.done)) }
                        TextButton({ moving = true }) { Text(stringResource(R.string.move)) }
                        TextButton({ batch("delete") }) {
                            Text(stringResource(R.string.delete_task))
                        }
                    }
                LazyColumn(Modifier.weight(1f)) {
                    if (rows.isEmpty())
                        item { Text(stringResource(R.string.empty), Modifier.padding(24.dp)) }
                    items(rows, key = { it.id }) { t ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable { if (selecting) select(t.id) else edit = t }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (selecting) Checkbox(t.id in chosen, { select(t.id) })
                            else
                                Checkbox(
                                    t.completed,
                                    { write(t, if (it) "complete" else "reopen") },
                                )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    t.title,
                                    textDecoration =
                                        if (t.completed) TextDecoration.LineThrough else null,
                                )
                                t.dueDate?.let {
                                    Text(it, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            IconToggleButton(t.important, { write(t.copy(important = it)) }) {
                                Text(
                                    if (t.important) "★" else "☆",
                                    style = MaterialTheme.typography.headlineSmall,
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                    if (tasks.size == max)
                        item {
                            TextButton({ limit += 100 }) { Text(stringResource(R.string.more)) }
                        }
                }
                Row(
                    Modifier.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        title,
                        { title = it },
                        Modifier.weight(1f).focusRequester(focus),
                        placeholder = { Text(stringResource(R.string.add)) },
                        singleLine = true,
                    )
                    Button(
                        {
                            val t =
                                Item(
                                    title = title.trim(),
                                    listId = list?.id ?: inbox!!,
                                    myDayDate =
                                        if (selected == null && view == R.string.day) today
                                        else null,
                                    important = selected == null && view == R.string.important,
                                )
                            write(t)
                            title = ""
                            if (
                                selected == null &&
                                    view !in listOf(R.string.day, R.string.important)
                            )
                                view = R.string.all_tasks
                        },
                        enabled = title.isNotBlank() && inbox != null,
                    ) {
                        Text("+")
                    }
                }
            }
        }
    }
    edit?.let { item ->
        Edit(
            item,
            lists,
            { edit = null },
            { delta ->
                val group = if (item.entityType == "list") lists else rows
                swap(item, group.getOrNull(group.indexOfFirst { it.id == item.id } + delta))
                edit = null
            },
            repo,
        ) { t, op ->
            write(t, op, item)
            edit = null
        }
    }
    if (settings) Connection(repo, { settings = false }, switch, dynamic, setDynamic)
}

@Composable
fun Edit(
    item: Item,
    lists: List<Item>,
    close: () -> Unit,
    shift: (Int) -> Unit,
    repo: Repo,
    save: (Item, String) -> Unit,
) {
    var t by remember { mutableStateOf(item) }
    var reminder by remember {
        mutableStateOf(
            t.reminder?.let {
                Instant.parse(it)
                    .atZone(ZoneId.systemDefault())
                    .toLocalDateTime()
                    .withNano(0)
                    .toString()
            } ?: ""
        )
    }
    var step by remember { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    AlertDialog(
        onDismissRequest = close,
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    t.title,
                    { t = t.copy(title = it) },
                    label = {
                        Text(
                            stringResource(
                                if (t.entityType == "list") R.string.new_list else R.string.add
                            )
                        )
                    },
                )
                if (item.title.isNotEmpty())
                    Row {
                        TextButton({ shift(-1) }) { Text(stringResource(R.string.sort_up)) }
                        TextButton({ shift(1) }) { Text(stringResource(R.string.sort_down)) }
                    }
                if (t.entityType == "list") {
                    OutlinedTextField(
                        t.group,
                        { t = t.copy(group = it) },
                        label = { Text(stringResource(R.string.group_name)) },
                    )
                    OutlinedTextField(
                        t.color,
                        { t = t.copy(color = it) },
                        label = { Text(stringResource(R.string.color)) },
                    )
                    OutlinedTextField(
                        t.icon,
                        { t = t.copy(icon = it) },
                        label = { Text(stringResource(R.string.icon)) },
                    )
                    if (repo.workspace != "local" && item.version > 0) Members(repo, t.id, close)
                }
                if (t.entityType == "task") {
                    FilterChip(
                        t.myDayDate == LocalDate.now().toString(),
                        {
                            t =
                                t.copy(
                                    myDayDate =
                                        if (t.myDayDate == LocalDate.now().toString()) null
                                        else LocalDate.now().toString()
                                )
                        },
                        { Text(stringResource(R.string.day)) },
                    )
                    OutlinedTextField(
                        t.notes,
                        { t = t.copy(notes = it) },
                        label = { Text(stringResource(R.string.notes)) },
                    )
                    OutlinedTextField(
                        t.dueDate ?: "",
                        { t = t.copy(dueDate = it.ifBlank { null }) },
                        label = { Text(stringResource(R.string.due) + " YYYY-MM-DD") },
                    )
                    OutlinedTextField(
                        t.dueTime ?: "",
                        {
                            t =
                                t.copy(
                                    dueTime = it.ifBlank { null },
                                    timeZone = ZoneId.systemDefault().id,
                                )
                        },
                        label = { Text(stringResource(R.string.time) + " HH:mm") },
                    )
                    OutlinedTextField(
                        reminder,
                        { reminder = it },
                        label = { Text(stringResource(R.string.reminder) + " YYYY-MM-DD HH:mm") },
                    )
                    if (reminder.isNotBlank()) {
                        Text(stringResource(R.string.alerts))
                        val context = repo.context
                        if (
                            Build.VERSION.SDK_INT >= 31 &&
                                !context
                                    .getSystemService(android.app.AlarmManager::class.java)
                                    .canScheduleExactAlarms()
                        ) {
                            TextButton({
                                context.startActivity(
                                    Intent(
                                            android.provider.Settings
                                                .ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                            android.net.Uri.parse("package:" + context.packageName),
                                        )
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }) {
                                Text(stringResource(R.string.exact_permission))
                            }
                        }
                    }
                    TextButton({
                        val i =
                            (frequencies.indexOf(t.recurrence?.frequency ?: "") + 1) %
                                frequencies.size
                        t =
                            t.copy(
                                recurrence = if (i == 0) null else Rule(frequencies[i]),
                                dueDate = t.dueDate ?: LocalDate.now().toString(),
                            )
                    }) {
                        Text(
                            stringResource(R.string.repeat) +
                                " · " +
                                stringResource(
                                    repeats[
                                        frequencies
                                            .indexOf(t.recurrence?.frequency ?: "")
                                            .coerceAtLeast(0)]
                                )
                        )
                    }
                    t.recurrence?.let { rule ->
                        OutlinedTextField(
                            rule.interval.toString(),
                            { n ->
                                t =
                                    t.copy(
                                        recurrence =
                                            rule.copy(
                                                interval = n.toIntOrNull()?.coerceIn(1, 999) ?: 1
                                            )
                                    )
                            },
                            label = { Text(stringResource(R.string.interval)) },
                        )
                        OutlinedTextField(
                            rule.endDate ?: "",
                            { d ->
                                t = t.copy(recurrence = rule.copy(endDate = d.ifBlank { null }))
                            },
                            label = { Text(stringResource(R.string.end_date)) },
                        )
                        FilterChip(
                            rule.basis == "completed",
                            {
                                t =
                                    t.copy(
                                        recurrence =
                                            rule.copy(
                                                basis =
                                                    if (rule.basis == "completed") "scheduled"
                                                    else "completed"
                                            )
                                    )
                            },
                            { Text(stringResource(R.string.from_completion)) },
                        )
                        if (rule.frequency == "monthly")
                            FilterChip(
                                rule.lastDayOfMonth,
                                {
                                    t =
                                        t.copy(
                                            recurrence =
                                                rule.copy(lastDayOfMonth = !rule.lastDayOfMonth)
                                        )
                                },
                                { Text(stringResource(R.string.last_day)) },
                            )
                        if (rule.frequency == "weekly")
                            Row(Modifier.horizontalScroll(rememberScrollState())) {
                                (1..7).forEach { day ->
                                    FilterChip(
                                        day in rule.weekdays,
                                        {
                                            t =
                                                t.copy(
                                                    recurrence =
                                                        rule.copy(
                                                            weekdays =
                                                                if (day in rule.weekdays)
                                                                    rule.weekdays - day
                                                                else rule.weekdays + day
                                                        )
                                                )
                                        },
                                        {
                                            Text(
                                                DayOfWeek.of(day)
                                                    .getDisplayName(
                                                        java.time.format.TextStyle.SHORT,
                                                        java.util.Locale.getDefault(),
                                                    )
                                            )
                                        },
                                    )
                                }
                            }
                    }
                    t.steps.forEach { s ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                s.completed,
                                { checked ->
                                    t =
                                        t.copy(
                                            steps =
                                                t.steps.map {
                                                    if (it.id == s.id) s.copy(completed = checked)
                                                    else it
                                                }
                                        )
                                },
                            )
                            OutlinedTextField(
                                s.title,
                                { value ->
                                    t =
                                        t.copy(
                                            steps =
                                                t.steps.map {
                                                    if (it.id == s.id) s.copy(title = value) else it
                                                }
                                        )
                                },
                                Modifier.weight(1f),
                            )
                            TextButton({
                                t = t.copy(steps = t.steps.filterNot { it.id == s.id })
                            }) {
                                Text("×")
                            }
                        }
                    }
                    Row {
                        OutlinedTextField(
                            step,
                            { step = it },
                            Modifier.weight(1f),
                            label = { Text(stringResource(R.string.steps)) },
                        )
                        TextButton({
                            if (step.isNotBlank()) {
                                t = t.copy(steps = t.steps + Step(title = step))
                                step = ""
                            }
                        }) {
                            Text("+")
                        }
                    }
                    TextButton(
                        {
                            t =
                                t.copy(
                                    listId =
                                        lists[
                                                (lists.indexOfFirst { it.id == t.listId } + 1) %
                                                    lists.size]
                                            .id
                                )
                        },
                        enabled = lists.isNotEmpty(),
                    ) {
                        Text(
                            stringResource(R.string.move) +
                                " · " +
                                (lists.find { it.id == t.listId }?.title ?: "")
                        )
                    }
                    TextButton({
                        save(
                            t.copy(
                                id = uid(),
                                version = 0,
                                sequence = "0",
                                recurrenceId = null,
                                completed = false,
                                completedAt = null,
                            ),
                            "patch",
                        )
                    }) {
                        Text(stringResource(R.string.copy_task))
                    }
                }
                var confirm by remember { mutableStateOf(false) }
                if (confirm)
                    AlertDialog(
                        onDismissRequest = { confirm = false },
                        text = { Text(stringResource(R.string.confirm_delete)) },
                        confirmButton = {
                            TextButton({ save(item, "delete") }) {
                                Text(stringResource(R.string.confirm))
                            }
                        },
                        dismissButton = {
                            TextButton({ confirm = false }) {
                                Text(stringResource(R.string.cancel))
                            }
                        },
                    )
                if (item.title.isNotEmpty())
                    TextButton({
                        if (t.entityType == "list") confirm = true else save(item, "delete")
                    }) {
                        Text(stringResource(R.string.delete_task))
                    }
                if (invalid)
                    Text(stringResource(R.string.invalid), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(
                {
                    try {
                        t.dueDate?.let { LocalDate.parse(it) }
                        t.dueTime?.let {
                            LocalTime.parse(it)
                            require(t.dueDate != null)
                        }
                        t.recurrence?.endDate?.let { LocalDate.parse(it) }
                        require(t.recurrence == null || t.dueDate != null)
                        val at =
                            reminder
                                .takeIf { it.isNotBlank() }
                                ?.let {
                                    LocalDateTime.parse(it.replace(' ', 'T'))
                                        .atZone(ZoneId.systemDefault())
                                        .toInstant()
                                        .toString()
                                }
                        if (at != null && Build.VERSION.SDK_INT >= 33)
                            permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        save(
                            t.copy(
                                reminder = at,
                                recurrence =
                                    t.recurrence?.copy(
                                        monthDay =
                                            if (
                                                t.dueDate == item.dueDate &&
                                                    (t.recurrence?.monthDay ?: 0) > 0
                                            )
                                                t.recurrence!!.monthDay
                                            else LocalDate.parse(t.dueDate).dayOfMonth
                                    ),
                            ),
                            "patch",
                        )
                    } catch (_: Exception) {
                        invalid = true
                    }
                },
                enabled = t.title.isNotBlank() && t.steps.none { it.title.isBlank() },
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } },
    )
}
