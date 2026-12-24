package io.github.nigh.nordo

import android.content.*
import android.os.*
import androidx.activity.*
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
            smart == R.string.overdue,
            search.trim(),
            limit,
            includeDropped = search.isNotBlank() || smart == R.string.not_todo,
        )
    }

    override fun onCleared() {
        repo.db.close()
    }
}

fun Context.localized(): Context {
    val lang = getSharedPreferences("workspaces", 0).getString("language", "").orEmpty()
    if (lang.isEmpty()) return this
    return createConfigurationContext(
        android.content.res.Configuration(resources.configuration).apply {
            setLocale(java.util.Locale.forLanguageTag(lang))
        }
    )
}

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(base.localized())

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent {
            val dark = isSystemInDarkTheme()
            val prefs = getSharedPreferences("workspaces", 0)
            var active by remember { mutableStateOf(Alarm.active(this)) }
            var dynamic by remember { mutableStateOf(prefs.getBoolean("dynamic", false)) }
            val colors =
                if (Build.VERSION.SDK_INT >= 31 && dynamic) {
                    if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
                } else if (dark) darkColorScheme()
                else
                    lightColorScheme(
                        primary = Color(0xff325db0),
                        surface = Color.White,
                        surfaceContainerLow = Color.White,
                        secondaryContainer = Color(0xffe6efff),
                    )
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
        R.string.not_todo,
        R.string.untagged,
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
    val c = LocalContext.current
    val lists by model.lists.collectAsStateWithLifecycle(emptyList())
    val rawTags by remember(repo) { repo.store.tags() }.collectAsStateWithLifecycle(emptyList())
    val tags = rawTags.filter { tag -> lists.any { it.id == tag.listId } }
    val inbox = lists.firstOrNull { it.inbox }?.id
    val scope = rememberCoroutineScope()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val messages = remember { SnackbarHostState() }
    var view by remember { mutableIntStateOf(R.string.day) }
    var selected by remember { mutableStateOf(intent.getStringExtra("list")) }
    val focus = remember { FocusRequester() }
    var query by remember { mutableStateOf("") }
    var title by remember { mutableStateOf(shared) }
    var draftId by remember { mutableStateOf<String?>(null) }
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
    var added by remember { mutableStateOf<String?>(null) }
    fun write(t: Item, op: String = "patch", original: Item? = null) {
        scope.launch {
            try {
                repo.write(t, op, original)
                if (repo.workspace != "local") launch { runCatching { repo.sync() } }
                if (
                    op == "delete" &&
                        t.entityType != "tag" &&
                        messages.showSnackbar(
                            c.getString(R.string.deleted),
                            c.getString(R.string.undo),
                        ) == SnackbarResult.ActionPerformed
                ) {
                    repo.write(t, "restore")
                    if (t.entityType == "task") added = t.id
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                messages.showSnackbar(c.getString(R.string.failed))
            }
        }
    }
    fun label(l: Item) = if (l.inbox) c.getString(R.string.inbox) else l.title
    val list = (lists + tags).find { it.id == selected }
    var limit by remember(view, selected, query) { mutableIntStateOf(100) }
    var collapsed by remember(view, selected, query) { mutableStateOf(setOf<Int>()) }
    val max =
        if (
            list?.entityType == "tag" ||
                view in
                    listOf(
                        R.string.planned,
                        R.string.untagged,
                        R.string.not_todo,
                        R.string.overdue,
                        R.string.suggestions,
                    ) && selected == null ||
                query.isNotBlank()
        )
            Int.MAX_VALUE
        else limit
    val tasks by
        remember(view, selected, list, today, query, max) {
                model.query(
                    if (list?.entityType == "tag") R.string.all_tasks else view,
                    list?.listId,
                    today,
                    query,
                    max,
                )
            }
            .collectAsStateWithLifecycle(emptyList())
    LaunchedEffect(lists, tags) {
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
        remember(tasks, view, query, selected, now, list) {
            tasks.filter { t ->
                if (query.isNotBlank())
                    (t.title + " " + t.notes + " " + t.steps.joinToString { it.title }).contains(
                        query,
                        true,
                    )
                else if (t.notToDo) selected == null && view == R.string.not_todo
                else if (list?.entityType == "tag")
                    list.id in t.tagIds || t.steps.any { list.id in it.tagIds }
                else if (selected != null) t.listId == selected
                else
                    when (view) {
                        R.string.not_todo -> false
                        R.string.untagged -> t.tagIds.isEmpty()
                        R.string.day -> t.myDayDate == today || t.doing && !t.completed
                        R.string.important -> t.important && !t.completed
                        R.string.planned -> !t.completed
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
                                !t.doing &&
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
    var searching by remember { mutableStateOf(false) }
    var expanded by remember(view, selected, query) { mutableStateOf(false) }
    val day = selected == null && view == R.string.day
    val account =
        if (repo.workspace == "local") stringResource(R.string.local)
        else
            c.getSharedPreferences("workspaces", 0).getString(repo.workspace + "-name", null)
                ?: "Nordo"
    val ordered = lists.sortedBy { it.group }
    val smartIcons = listOf("☀", "☆", "▦", "☷", "✓", "⊘", "#", "◷", "✧")
    BackHandler(searching) {
        searching = false
        query = ""
    }
    BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }
    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = drawer.isOpen,
        drawerContent = {
            ModalDrawerSheet {
                LazyColumn(
                    Modifier.weight(1f).padding(horizontal = 10.dp),
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    itemsIndexed(smart + R.string.suggestions) { i, v ->
                        NavigationDrawerItem(
                            { Text(stringResource(v)) },
                            selected == null && view == v,
                            {
                                selected = null
                                view = v
                                query = ""
                                searching = false
                                scope.launch { drawer.close() }
                            },
                            icon = {
                                Text(
                                    smartIcons[i],
                                    fontSize = 22.sp,
                                    color =
                                        if (isSystemInDarkTheme()) MaterialTheme.colorScheme.primary
                                        else accent(v, null),
                                )
                            },
                        )
                    }
                    item { HorizontalDivider(Modifier.padding(10.dp)) }
                    item { Text(stringResource(R.string.tags), Modifier.padding(12.dp)) }
                    items(tags.sortedBy { it.group }, key = { it.id }) { tag ->
                        NavigationDrawerItem(
                            {
                                Text(
                                    (tag.group.takeIf { it.isNotBlank() }?.plus(" / ") ?: "") +
                                        tag.title
                                )
                            },
                            selected == tag.id,
                            {
                                selected = tag.id
                                query = ""
                                searching = false
                                scope.launch { drawer.close() }
                            },
                            icon = { Text(tag.icon.ifBlank { "#" }, color = accent(view, tag)) },
                        )
                    }
                    item {
                        TextButton(
                            {
                                edit =
                                    Item(
                                        title = "",
                                        listId = list?.listId ?: inbox!!,
                                        entityType = "tag",
                                    )
                            },
                            enabled = inbox != null,
                        ) {
                            Text("＋ " + stringResource(R.string.new_tag))
                        }
                    }
                    item { Text(stringResource(R.string.spaces), Modifier.padding(12.dp)) }
                    itemsIndexed(ordered) { i, l ->
                        if (l.group.isNotBlank() && ordered.getOrNull(i - 1)?.group != l.group)
                            Text(
                                l.group,
                                Modifier.padding(14.dp),
                                style = MaterialTheme.typography.titleSmall,
                            )
                        NavigationDrawerItem(
                            { Text(label(l)) },
                            selected == l.id,
                            {
                                selected = l.id
                                query = ""
                                searching = false
                                scope.launch { drawer.close() }
                            },
                            icon = {
                                Text(
                                    l.icon.ifBlank { if (l.inbox) "⌂" else "☰" },
                                    color =
                                        if (isSystemInDarkTheme()) MaterialTheme.colorScheme.primary
                                        else accent(view, l),
                                    fontSize = 20.sp,
                                )
                            },
                        )
                    }
                }
                HorizontalDivider()
                TextButton(
                    {
                        val id = uid()
                        edit = Item(id, "", id, "list")
                    },
                    Modifier.padding(8.dp),
                ) {
                    Text("＋   " + stringResource(R.string.new_list))
                }
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        onClick = { settings = true },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                    ) {
                        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                            Text(account.take(1).uppercase(), fontWeight = FontWeight.Bold)
                        }
                    }
                    Column(
                        Modifier.weight(1f).padding(horizontal = 12.dp).clickable {
                            settings = true
                        }
                    ) {
                        Text(account, style = MaterialTheme.typography.titleMedium)
                        Text("Nordo", style = MaterialTheme.typography.bodySmall)
                    }
                    Tool("⚙", R.string.settings) { settings = true }
                }
            }
        },
    ) {
        Box(Modifier.fillMaxSize()) {
            Landscape(accent(view, list), day)
            Scaffold(
                containerColor = Color.Transparent,
                contentColor = Color.White,
                snackbarHost = { SnackbarHost(messages) },
            ) { padding ->
                Column(Modifier.padding(padding).imePadding().padding(horizontal = 14.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.weight(1f))
                        if (day)
                            Tool("✧", R.string.suggestions) {
                                view = R.string.suggestions
                                query = ""
                                searching = false
                            }
                        Tool(if (searching) "×" else "search", R.string.search) {
                            searching = !searching
                            query = ""
                        }
                        TextButton({
                            selecting = !selecting
                            chosen = emptySet()
                        }) {
                            Text(
                                stringResource(
                                    if (selecting) R.string.cancel else R.string.select_items
                                ),
                                color = Color.White,
                            )
                        }
                        if (list != null && !list.inbox)
                            Tool("•••", R.string.settings) { edit = list }
                    }
                    if (searching)
                        Surface(shape = RoundedCornerShape(10.dp)) {
                            TextField(
                                query,
                                { query = it },
                                Modifier.fillMaxWidth(),
                                placeholder = { Text(stringResource(R.string.search)) },
                                singleLine = true,
                            )
                        }
                    else {
                        Text(
                            list?.let { label(it) } ?: stringResource(view),
                            Modifier.padding(horizontal = 6.dp),
                            style = MaterialTheme.typography.headlineLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        if (day)
                            Text(
                                now.format(
                                    java.time.format.DateTimeFormatter.ofPattern(
                                        android.text.format.DateFormat.getBestDateTimePattern(
                                            LocalContext.current.resources.configuration.locales[0],
                                            "EEEEMMMMd",
                                        )
                                    )
                                ),
                                Modifier.padding(horizontal = 6.dp),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                    }
                    Spacer(Modifier.height(16.dp))
                    if (selecting)
                        Row(
                            Modifier.background(
                                    MaterialTheme.colorScheme.surface,
                                    RoundedCornerShape(8.dp),
                                )
                                .horizontalScroll(rememberScrollState())
                        ) {
                            TextButton({ batch("complete") }) {
                                Text(stringResource(R.string.done))
                            }
                            TextButton({ moving = true }) { Text(stringResource(R.string.move)) }
                            TextButton({ batch("delete") }) {
                                Text(stringResource(R.string.delete_task))
                            }
                        }
                    val completed = rows.filter { it.completed }
                    val planning = selected == null && view == R.string.planned && query.isBlank()
                    val active =
                        rows
                            .filterNot { it.completed }
                            .let { tasks ->
                                if (planning)
                                    tasks.sortedWith(
                                        compareBy({ it.dueDate ?: "9999-99-99" }, { it.dueTime })
                                    )
                                else if (day) tasks.sortedByDescending { it.doing } else tasks
                            }
                    val taskList = key(view, selected, query) { rememberLazyListState() }
                    val groups =
                        if (planning || day && query.isBlank())
                            active.groupBy { task ->
                                val date = task.dueDate
                                when {
                                    !planning ->
                                        if (task.doing) R.string.doing else R.string.today_label
                                    date == null -> R.string.unscheduled
                                    date < today ||
                                        task.dueTime != null &&
                                            LocalDateTime.parse(date + "T" + task.dueTime)
                                                .atZone(ZoneId.of(task.timeZone))
                                                .isBefore(now) -> R.string.overdue
                                    date == today -> R.string.today_label
                                    date == now.plusDays(1).toLocalDate().toString() ->
                                        R.string.tomorrow
                                    date <= now.plusDays(7).toLocalDate().toString() ->
                                        R.string.week_ahead
                                    else -> R.string.later
                                }
                            }
                        else null
                    LaunchedEffect(added, active, collapsed) {
                        val id = added ?: return@LaunchedEffect
                        var index = active.indexOfFirst { it.id == id }
                        if (groups != null && index >= 0) {
                            index = 0
                            for ((section, tasks) in groups) {
                                index++
                                val position = tasks.indexOfFirst { it.id == id }
                                if (position >= 0) {
                                    if (section in collapsed) {
                                        collapsed = collapsed - section
                                        return@LaunchedEffect
                                    }
                                    index += position
                                    break
                                }
                                if (section !in collapsed) index += tasks.size
                            }
                        }
                        if (index >= 0) {
                            taskList.scrollToItem(index)
                            added = null
                        }
                    }
                    val onlyDone = selected == null && view == R.string.completed && query.isEmpty()
                    if (rows.isEmpty()) {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                            Box(
                                Modifier.fillMaxWidth().padding(top = 64.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = Color.Black.copy(alpha = .24f),
                                    contentColor = Color.White,
                                ) {
                                    Column(
                                        Modifier.padding(24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Text(if (day) "☀" else "✓", fontSize = 36.sp)
                                        Text(
                                            stringResource(R.string.empty),
                                            Modifier.padding(top = 8.dp),
                                        )
                                        if (day)
                                            TextButton({ view = R.string.suggestions }) {
                                                Text(
                                                    stringResource(R.string.suggestions),
                                                    color = Color.White,
                                                )
                                            }
                                    }
                                }
                            }
                        }
                    } else
                        LazyColumn(
                            Modifier.weight(1f).fillMaxWidth().testTag("tasks"),
                            state = taskList,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            fun cards(items: List<Item>) {
                                items(items, key = { it.id }) { t ->
                                    TaskCard(
                                        t,
                                        tags,
                                        list?.takeIf { it.entityType == "tag" }?.id,
                                        selecting,
                                        t.id in chosen,
                                        today,
                                        { if (selecting) select(t.id) else edit = t },
                                        {
                                            selecting = true
                                            select(t.id)
                                        },
                                    ) { updated, op ->
                                        write(updated, op, t)
                                    }
                                }
                            }
                            if (groups != null) {
                                groups.forEach { (section, group) ->
                                    item {
                                        Surface(
                                            onClick = {
                                                collapsed =
                                                    if (section in collapsed) collapsed - section
                                                    else collapsed + section
                                            },
                                            shape = RoundedCornerShape(10.dp),
                                            color =
                                                if (section == R.string.unscheduled)
                                                    MaterialTheme.colorScheme.secondaryContainer
                                                else MaterialTheme.colorScheme.surface,
                                        ) {
                                            Text(
                                                (if (section in collapsed) "▸ " else "▾ ") +
                                                    stringResource(section) +
                                                    " · " +
                                                    group.size,
                                                Modifier.padding(10.dp),
                                            )
                                        }
                                    }
                                    if (section !in collapsed) cards(group)
                                }
                            } else cards(active)
                            if (completed.isNotEmpty() && !onlyDone)
                                item {
                                    TextButton(
                                        { expanded = !expanded },
                                        colors =
                                            ButtonDefaults.textButtonColors(
                                                containerColor = Color.Black.copy(alpha = .32f),
                                                contentColor = Color.White,
                                            ),
                                    ) {
                                        Text(
                                            (if (expanded) "⌄  " else "›  ") +
                                                stringResource(R.string.completed) +
                                                "  " +
                                                completed.size
                                        )
                                    }
                                }
                            if (expanded || onlyDone || query.isNotBlank()) cards(completed)
                            if (tasks.size == max)
                                item {
                                    TextButton({ limit += 100 }) {
                                        Text(stringResource(R.string.more), color = Color.White)
                                    }
                                }
                        }
                    fun draft() =
                        Item(
                            title = title.trim(),
                            listId = list?.listId ?: inbox!!,
                            tagIds =
                                if (list?.entityType == "tag") listOf(list.id) else emptyList(),
                            myDayDate = if (day) today else null,
                            important = selected == null && view == R.string.important,
                        )
                    fun submit() {
                        if (title.isBlank() || inbox == null) return
                        val task = draft()
                        if (tasks.size == limit) limit += 100
                        added = task.id
                        write(task)
                        title = ""
                        if (
                            selected == null &&
                                view !in
                                    listOf(
                                        R.string.planned,
                                        R.string.untagged,
                                        R.string.day,
                                        R.string.important,
                                    )
                        )
                            view = R.string.all_tasks
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Tool("☰", R.string.menu) { scope.launch { drawer.open() } }
                        Surface(
                            Modifier.weight(1f).padding(vertical = 10.dp),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    { submit() },
                                    enabled = title.isNotBlank() && inbox != null,
                                ) {
                                    Text("+", fontSize = 26.sp)
                                }
                                TextField(
                                    title,
                                    { title = it },
                                    Modifier.weight(1f).focusRequester(focus),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = { submit() }),
                                    placeholder = { Text(stringResource(R.string.add)) },
                                    singleLine = true,
                                    colors =
                                        TextFieldDefaults.colors(
                                            focusedContainerColor = Color.Transparent,
                                            unfocusedContainerColor = Color.Transparent,
                                            focusedIndicatorColor = Color.Transparent,
                                            unfocusedIndicatorColor = Color.Transparent,
                                        ),
                                )
                                if (inbox != null)
                                    Tool("calendar", R.string.task_details) {
                                        edit = draft().also { draftId = it.id }
                                    }
                            }
                        }
                    }
                }
            }
        }
    }
    edit?.let { item ->
        Edit(
            item,
            lists,
            {
                edit = null
                draftId = null
            },
            { delta ->
                val group =
                    if (item.entityType == "list") lists
                    else if (item.entityType == "tag") tags else rows
                swap(item, group.getOrNull(group.indexOfFirst { it.id == item.id } + delta))
                edit = null
            },
            repo,
            item.id == draftId,
        ) { t, op ->
            if (item.id == draftId) {
                title = ""
                draftId = null
            }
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
    draft: Boolean,
    save: (Item, String) -> Unit,
) {
    val context = LocalContext.current
    var t by remember { mutableStateOf(item) }
    fun first(rule: Rule, start: String): LocalDate {
        val date = rule.first(LocalDate.parse(start))
        if (
            item.recurrence == null &&
                date == LocalDate.now() &&
                t.dueTime != null &&
                LocalTime.parse(t.dueTime) < LocalTime.now()
        )
            return LocalDate.parse(
                requireNotNull(rule.copy(basis = "scheduled").next(date.toString(), Instant.now()))
            )
        return date
    }
    val tags by remember(repo) { repo.store.tags() }.collectAsStateWithLifecycle(emptyList())
    var target by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    var before by remember {
        mutableIntStateOf(
            runCatching {
                    (LocalDate.parse(item.dueDate).toEpochDay() -
                            Instant.parse(item.reminder)
                                .atZone(
                                    ZoneId.of(
                                        item.recurrence?.timeZone ?: ZoneId.systemDefault().id
                                    )
                                )
                                .toLocalDate()
                                .toEpochDay())
                        .toInt()
                }
                .getOrDefault(0)
        )
    }
    var start by remember { mutableStateOf(item.dueDate ?: LocalDate.now().toString()) }
    fun toggleTag(id: String) {
        fun toggle(ids: List<String>) = if (id in ids) ids - id else ids + id
        t =
            if (target == null) t.copy(tagIds = toggle(t.tagIds))
            else
                t.copy(
                    steps =
                        t.steps.map {
                            if (it.id == target) it.copy(tagIds = toggle(it.tagIds)) else it
                        }
                )
    }
    var reminder by remember {
        mutableStateOf(
            t.reminder?.let {
                Instant.parse(it)
                    .atZone(ZoneId.of(item.recurrence?.timeZone ?: ZoneId.systemDefault().id))
                    .toLocalDateTime()
                    .withNano(0)
                    .toString()
            } ?: ""
        )
    }
    var step by remember { mutableStateOf("") }
    var expired by remember { mutableStateOf(false) }
    var invalid by remember { mutableStateOf(false) }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    DetailPage(
        onDismissRequest = close,
        title = {
            Text(
                stringResource(
                    if (t.entityType == "task") R.string.task_details else R.string.rename
                )
            )
        },
        text = {
            Column(
                Modifier.fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    t.title,
                    { t = t.copy(title = it) },
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = MaterialTheme.typography.titleLarge,
                    trailingIcon = {
                        if (t.entityType == "task")
                            Tool(if (t.important) "★" else "☆", R.string.important) {
                                t = t.copy(important = !t.important)
                            }
                    },
                    label = {
                        Text(
                            stringResource(
                                if (t.entityType == "tag") R.string.new_tag
                                else if (t.entityType == "list") R.string.new_list else R.string.add
                            )
                        )
                    },
                )
                if (!draft && item.title.isNotEmpty())
                    Row {
                        TextButton({ shift(-1) }) { Text(stringResource(R.string.sort_up)) }
                        TextButton({ shift(1) }) { Text(stringResource(R.string.sort_down)) }
                    }
                if (t.entityType != "task") {
                    OutlinedTextField(
                        t.group,
                        { t = t.copy(group = it) },
                        label = { Text(stringResource(R.string.group_name)) },
                    )
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        listOf("#325593", "#963E63", "#176858", "#9B4637", "#69419B").forEach { hex
                            ->
                            IconButton(
                                { t = t.copy(color = hex) },
                                Modifier.semantics { contentDescription = hex },
                            ) {
                                Box(
                                    Modifier.size(34.dp)
                                        .background(
                                            Color(android.graphics.Color.parseColor(hex)),
                                            CircleShape,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(if (t.color == hex) "✓" else "", color = Color.White)
                                }
                            }
                        }
                    }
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
                    if (t.entityType == "list" && repo.workspace != "local" && item.version > 0)
                        Members(repo, t.id, close)
                }
                if (t.entityType == "task") {
                    if (!t.completed)
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(R.string.todo, R.string.doing, R.string.not_todo).forEach {
                                status ->
                                FilterChip(
                                    status ==
                                        when {
                                            t.notToDo -> R.string.not_todo
                                            t.doing -> R.string.doing
                                            else -> R.string.todo
                                        },
                                    {
                                        t =
                                            t.copy(
                                                doing = status == R.string.doing,
                                                notToDo = status == R.string.not_todo,
                                            )
                                    },
                                    { Text(stringResource(status)) },
                                )
                            }
                        }
                    val child = t.steps.find { it.id == target }
                    Text(stringResource(R.string.tags) + " · " + (child?.title ?: t.title))
                    val available = tags.filter { it.listId == t.listId }
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (child != null) TextButton({ target = null }) { Text("↩ " + t.title) }
                        available
                            .filter { it.title.contains(filter.trim(), true) }
                            .forEach { tag ->
                                FilterChip(
                                    tag.id in (child?.tagIds ?: t.tagIds),
                                    { toggleTag(tag.id) },
                                    { Text("#" + tag.title) },
                                )
                            }
                    }
                    OutlinedTextField(
                        filter,
                        { filter = it },
                        label = { Text(stringResource(R.string.tag_search)) },
                        trailingIcon = {
                            TextButton(
                                {
                                    val tag =
                                        Item(
                                            title = filter.trim(),
                                            listId = t.listId,
                                            entityType = "tag",
                                        )
                                    scope.launch {
                                        try {
                                            repo.write(tag)
                                            toggleTag(tag.id)
                                            filter = ""
                                        } catch (e: Exception) {
                                            if (e is CancellationException) throw e
                                            invalid = true
                                        }
                                    }
                                },
                                enabled =
                                    filter.isNotBlank() &&
                                        available.none { it.title.equals(filter.trim(), true) },
                            ) {
                                Text("＋")
                            }
                        },
                    )
                    Text(stringResource(R.string.steps))
                    t.steps.forEachIndexed { index, s ->
                        if (t.steps.size > 1)
                            Row {
                                for (delta in listOf(-1, 1)) {
                                    val i = index + delta
                                    TextButton(
                                        {
                                            val ordered = t.steps.toMutableList()
                                            ordered.add(i, ordered.removeAt(index))
                                            t = t.copy(steps = ordered)
                                        },
                                        enabled = i in t.steps.indices,
                                    ) {
                                        Text(
                                            stringResource(
                                                if (delta < 0) R.string.sort_up
                                                else R.string.sort_down
                                            )
                                        )
                                    }
                                }
                            }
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
                                target = if (target == s.id) null else s.id
                                filter = ""
                            }) {
                                Text("# " + s.tagIds.size)
                            }
                            TextButton({
                                if (target == s.id) target = null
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
                    HorizontalDivider()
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
                    if (t.recurrence != null)
                        TextButton({ chooseDate(context, start) { start = it } }) {
                            Text(stringResource(R.string.start_date) + " · " + start)
                        }
                    else
                        OutlinedTextField(
                            t.dueDate ?: "",
                            { t = t.copy(dueDate = it.ifBlank { null }) },
                            modifier = Modifier.fillMaxWidth(),
                            trailingIcon = {
                                Tool("calendar", R.string.due) {
                                    chooseDate(context, t.dueDate) {
                                        t =
                                            t.copy(
                                                dueDate = it,
                                                timeZone = ZoneId.systemDefault().id,
                                            )
                                    }
                                }
                            },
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
                        modifier = Modifier.fillMaxWidth(),
                        trailingIcon = {
                            Tool("calendar", R.string.time) {
                                chooseTime(context, t.dueTime) {
                                    t =
                                        t.copy(
                                            dueTime = it,
                                            dueDate = t.dueDate ?: LocalDate.now().toString(),
                                            timeZone = ZoneId.systemDefault().id,
                                        )
                                }
                            }
                        },
                        label = { Text(stringResource(R.string.time) + " HH:mm") },
                    )
                    if (t.recurrence != null) {
                        Row {
                            TextButton({
                                chooseTime(context, reminder.takeLast(5)) {
                                    reminder = start + "T" + it
                                }
                            }) {
                                Text(
                                    stringResource(R.string.reminder) + " · " + reminder.takeLast(5)
                                )
                            }
                            if (reminder.isNotEmpty()) TextButton({ reminder = "" }) { Text("×") }
                        }
                        if (reminder.isNotEmpty())
                            OutlinedTextField(
                                before.toString(),
                                { before = it.toIntOrNull()?.coerceIn(0, 9999) ?: 0 },
                                label = { Text(stringResource(R.string.days_before)) },
                            )
                    } else
                        OutlinedTextField(
                            reminder,
                            { reminder = it },
                            modifier = Modifier.fillMaxWidth(),
                            trailingIcon = {
                                Tool("calendar", R.string.reminder) {
                                    chooseDate(context, reminder.take(10)) { date ->
                                        chooseTime(context, reminder.takeLast(5)) {
                                            reminder = date + "T" + it
                                        }
                                    }
                                }
                            },
                            label = {
                                Text(stringResource(R.string.reminder) + " YYYY-MM-DD HH:mm")
                            },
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
                    var picking by remember { mutableStateOf(false) }
                    Box {
                        TextButton({ picking = true }) {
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
                        DropdownMenu(picking, { picking = false }) {
                            frequencies.forEachIndexed { i, f ->
                                DropdownMenuItem(
                                    { Text(stringResource(repeats[i])) },
                                    {
                                        picking = false
                                        val date = runCatching {
                                            LocalDate.parse(t.dueDate)
                                        }
                                            .getOrDefault(LocalDate.now())
                                        start = date.toString()
                                        t =
                                            t.copy(
                                                recurrence =
                                                    if (i == 0) null
                                                    else
                                                        Rule(
                                                            f,
                                                            monthDay = date.dayOfMonth,
                                                            month =
                                                                if (f == "yearly") date.monthValue
                                                                else 0,
                                                        ),
                                                dueDate = start,
                                            )
                                    },
                                )
                            }
                        }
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
                        val monthly = rule.frequency == "monthly"
                        val yearly = rule.frequency == "yearly"
                        if (monthly || yearly) {
                            if (yearly)
                                NumberChoice(
                                    R.string.month_label,
                                    rule.month.takeIf { it > 0 }
                                        ?: LocalDate.parse(start).monthValue,
                                    1..12,
                                ) {
                                    t = t.copy(recurrence = rule.copy(month = it))
                                }
                            Row(Modifier.horizontalScroll(rememberScrollState())) {
                                FilterChip(
                                    rule.lastDayOfMonth,
                                    {
                                        t =
                                            t.copy(
                                                recurrence =
                                                    rule.copy(
                                                        lastDayOfMonth = !rule.lastDayOfMonth,
                                                        ordinal = 0,
                                                    )
                                            )
                                    },
                                    { Text(stringResource(R.string.last_day)) },
                                )
                                FilterChip(
                                    rule.ordinal != 0,
                                    {
                                        t =
                                            t.copy(
                                                recurrence =
                                                    rule.copy(
                                                        lastDayOfMonth = false,
                                                        ordinal = if (rule.ordinal == 0) 1 else 0,
                                                        weekday = 1,
                                                    )
                                            )
                                    },
                                    { Text(stringResource(R.string.ordinal)) },
                                )
                            }
                            if (rule.ordinal != 0) {
                                NumberChoice(R.string.ordinal, rule.ordinal, -1..5) {
                                    t = t.copy(recurrence = rule.copy(ordinal = it))
                                }
                                NumberChoice(R.string.weekly, rule.weekday, 1..7) {
                                    t = t.copy(recurrence = rule.copy(weekday = it))
                                }
                            } else if (!rule.lastDayOfMonth)
                                NumberChoice(
                                    R.string.month_day,
                                    rule.monthDay.takeIf { it > 0 }
                                        ?: LocalDate.parse(start).dayOfMonth,
                                    1..31,
                                ) {
                                    t = t.copy(recurrence = rule.copy(monthDay = it))
                                }
                        }
                        val end = rule.endDate?.let { LocalDate.parse(it) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton({
                                if (monthly || yearly) {
                                    val from = LocalDate.parse(start)
                                    t =
                                        t.copy(
                                            recurrence =
                                                rule.copy(
                                                    endDate =
                                                        YearMonth.of(
                                                                from.year,
                                                                if (yearly) 12 else from.monthValue,
                                                            )
                                                            .atEndOfMonth()
                                                            .toString()
                                                )
                                        )
                                } else
                                    chooseDate(context, rule.endDate) { date ->
                                        t = t.copy(recurrence = rule.copy(endDate = date))
                                    }
                            }) {
                                Text(
                                    stringResource(R.string.end_date) +
                                        " · " +
                                        (end?.toString()
                                            ?.take(if (yearly) 4 else if (monthly) 7 else 10)
                                            ?: stringResource(R.string.forever))
                                )
                            }
                            if (end != null)
                                Tool("×", R.string.forever) {
                                    t = t.copy(recurrence = rule.copy(endDate = null))
                                }
                        }
                        if (end != null && (monthly || yearly)) {
                            OutlinedTextField(
                                end.year.toString(),
                                { year ->
                                    year
                                        .toIntOrNull()
                                        ?.takeIf { it in 1..9999 }
                                        ?.let {
                                            t =
                                                t.copy(
                                                    recurrence =
                                                        rule.copy(
                                                            endDate =
                                                                YearMonth.of(it, end.month)
                                                                    .atEndOfMonth()
                                                                    .toString()
                                                        )
                                                )
                                        }
                                },
                                label = { Text(stringResource(R.string.year_label)) },
                            )
                            if (monthly)
                                NumberChoice(R.string.month_label, end.monthValue, 1..12) { month ->
                                    t =
                                        t.copy(
                                            recurrence =
                                                rule.copy(
                                                    endDate =
                                                        YearMonth.of(end.year, month)
                                                            .atEndOfMonth()
                                                            .toString()
                                                )
                                        )
                                }
                        }
                        val preview = runCatching {
                            val first = first(rule, start).toString()
                            generateSequence(first) {
                                    rule.copy(basis = "scheduled").next(it, Instant.now())
                                }
                                .take(3)
                                .takeWhile { rule.endDate == null || it <= rule.endDate }
                                .joinToString(" · ")
                        }
                            .getOrDefault("")
                        Text(
                            stringResource(R.string.next_three) +
                                (if (rule.basis == "completed")
                                    " (" + stringResource(R.string.estimate) + ")"
                                else "") +
                                " · " +
                                preview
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
                                                        LocalContext.current.resources.configuration
                                                            .locales[0],
                                                    )
                                            )
                                        },
                                    )
                                }
                            }
                    }
                    HorizontalDivider()
                    OutlinedTextField(
                        t.notes,
                        { t = t.copy(notes = it) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        label = { Text(stringResource(R.string.notes)) },
                    )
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
                                (lists
                                    .find { it.id == t.listId }
                                    ?.let {
                                        if (it.inbox) context.getString(R.string.inbox)
                                        else it.title
                                    } ?: "")
                        )
                    }
                    if (!draft)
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
                var affected by remember { mutableIntStateOf(0) }
                LaunchedEffect(confirm) {
                    if (confirm && item.entityType == "tag")
                        affected =
                            repo.store.all().count {
                                it.entityType == "task" &&
                                    (item.id in it.tagIds ||
                                        it.steps.any { s -> item.id in s.tagIds })
                            }
                }
                if (confirm)
                    AlertDialog(
                        onDismissRequest = { confirm = false },
                        text = {
                            Text(
                                stringResource(
                                    if (t.entityType == "tag") R.string.tag_delete
                                    else R.string.confirm_delete
                                ) + (if (t.entityType == "tag") " (" + affected + ")" else "")
                            )
                        },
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
                if (!draft && item.title.isNotEmpty())
                    TextButton({
                        if (t.entityType != "task") confirm = true else save(item, "delete")
                    }) {
                        Text(stringResource(R.string.delete_task))
                    }
                if (expired) Text(stringResource(R.string.past_reminder))
                if (invalid)
                    Text(stringResource(R.string.invalid), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(
                {
                    try {
                        if (t.entityType == "tag")
                            require(
                                tags.none {
                                    it.listId == t.listId &&
                                        it.id != t.id &&
                                        it.title.equals(t.title.trim(), true)
                                }
                            )
                        if (
                            item.notToDo &&
                                !t.notToDo &&
                                item.reminder != null &&
                                Instant.parse(item.reminder) < Instant.now() &&
                                !expired &&
                                reminder.isNotEmpty()
                        ) {
                            reminder = ""
                            expired = true
                            return@Button
                        }
                        t.recurrence?.let { r ->
                            val date = first(r, start)
                            require(r.endDate == null || date.toString() <= r.endDate)
                            t = t.copy(dueDate = date.toString())
                            if (reminder.isNotBlank())
                                reminder =
                                    date.minusDays(before.toLong()).toString() +
                                        "T" +
                                        reminder.takeLast(5)
                        }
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
                                        .atZone(
                                            ZoneId.of(
                                                t.recurrence?.timeZone ?: ZoneId.systemDefault().id
                                            )
                                        )
                                        .toInstant()
                                        .toString()
                                }
                        if (at != null && Build.VERSION.SDK_INT >= 33)
                            permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        save(
                            t.copy(reminder = at),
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

@Composable
private fun NumberChoice(label: Int, value: Int, choices: IntRange, change: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val locale = LocalContext.current.resources.configuration.locales[0]
    @Composable
    fun name(n: Int): String =
        when {
            n == -1 -> stringResource(R.string.last_week)
            label == R.string.weekly ->
                DayOfWeek.of(n).getDisplayName(java.time.format.TextStyle.FULL, locale)
            else -> n.toString()
        }
    Box {
        TextButton({ expanded = true }) { Text(stringResource(label) + " · " + name(value)) }
        DropdownMenu(expanded, { expanded = false }) {
            choices
                .filter { it != 0 }
                .forEach { n ->
                    DropdownMenuItem(
                        { Text(name(n)) },
                        {
                            change(n)
                            expanded = false
                        },
                    )
                }
        }
    }
}
