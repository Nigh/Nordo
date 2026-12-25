package io.github.nigh.nordo

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.*

class OfflineTest {
    @get:org.junit.Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test
    fun createThenReopen() {
        val title = "Read " + uid()
        ui.onNodeWithText(ui.activity.getString(R.string.day)).performClick()
        ui.onNodeWithText(ui.activity.getString(R.string.add)).performTextInput(title)
        ui.waitUntil(10000) {
            ui.onAllNodes(hasText("+") and isEnabled()).fetchSemanticsNodes().size == 1
        }
        ui.onNodeWithText("+").performClick()
        ui.waitUntil(10000) { ui.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        ui.activityRule.scenario.recreate()
        ui.onNodeWithText(ui.activity.getString(R.string.day)).performClick()
        ui.waitUntil(10000) { ui.onAllNodesWithTag("tasks").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("tasks").performScrollToNode(hasText(title))
        ui.waitUntil(10000) { ui.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(title).performTouchInput { swipeLeft() }
        val undo = ui.activity.getString(R.string.undo)
        ui.waitUntil(5000) { ui.onAllNodesWithText(undo).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(undo).performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription(ui.activity.getString(R.string.menu)).performClick()
        ui.onNodeWithText(ui.activity.getString(R.string.planned)).performClick()
        ui.waitUntil(5000) {
            ui.onAllNodesWithText(ui.activity.getString(R.string.unscheduled), substring = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        ui.onNodeWithTag("tasks").performScrollToNode(hasText(title))
        ui.onNodeWithText(title).assertExists()
        val repo = Repo(ui.activity)
        runBlocking {
            val t = repo.store.all().single { it.title == title }
            Assert.assertTrue(repo.store.pending().isEmpty())
            val tag = Item(title = uid(), listId = t.listId, entityType = "tag")
            repo.write(tag)
            val tagged =
                t.copy(
                    doing = true,
                    myDayDate = null,
                    tagIds = listOf(tag.id),
                    steps = listOf(Step(title = "child", tagIds = listOf(tag.id))),
                )
            repo.write(tagged)
            Assert.assertTrue(
                repo.store
                    .tasks(
                        null,
                        java.time.LocalDate.now().toString(),
                        null,
                        false,
                        false,
                        "",
                        Int.MAX_VALUE,
                    )
                    .first()
                    .any { it.id == t.id }
            )
            repo.write(tag, "delete")
            val clean = repo.store.get(t.id)!!
            Assert.assertTrue(clean.tagIds.isEmpty() && clean.steps.single().tagIds.isEmpty())
            repo.write(clean.copy(notToDo = true))
            Assert.assertFalse(repo.store.get(t.id)!!.doing)
            repo.write(clean.copy(doing = false))
            repo.write(t, "complete")
            Assert.assertTrue(repo.store.get(t.id)!!.completed)
        }
        repo.db.close()
        menuAndOrdering()
    }

    private fun menuAndOrdering() {
        fun label(id: Int) = ui.activity.getString(id)
        fun nav(id: Int) = ui.onNodeWithText(label(id))
        fun back() = InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        fun top(node: SemanticsNodeInteraction) = node.fetchSemanticsNode().boundsInRoot.top
        fun move(source: SemanticsNodeInteraction, target: SemanticsNodeInteraction) {
            val a = source.fetchSemanticsNode().boundsInRoot
            val b = target.fetchSemanticsNode().boundsInRoot
            source.performTouchInput {
                down(center)
                advanceEventTime(700)
                move()
                val distance = b.center.y - a.center.y + b.height / 4
                repeat(12) { moveBy(Offset(0f, distance / 12), 16) }
                up()
            }
        }
        val repo = Repo(ui.activity)
        val inbox = runBlocking { repo.store.meta("inbox")!! }
        val prefix = uid().take(6)
        val tags = List(20) { Item(title = "$prefix tag $it", entityType = "tag", listId = inbox, sortKey = "00%02d".format(it)) }
        val tasks = List(3) {
            Item(title = "$prefix $it", listId = inbox, important = true, sortKey = "000$it",
                steps = if (it == 0) listOf(Step(title = "alpha"), Step(title = "beta")) else emptyList())
        }
        val key = "taskOrder/v1/smart/all_tasks"
        val important = "taskOrder/v1/smart/important"
        val before = runBlocking { repo.store.meta(key) }
        val other = runBlocking { repo.store.meta(important) }
        try {
            runBlocking {
                repo.db.withTransaction {
                    (tags + tasks).forEach { repo.store.put(it) }
                    repo.store.set(Meta(key, "[]"))
                    repo.store.set(Meta(important, "[]"))
                }
            }
            ui.activityRule.scenario.recreate()
            val first = listOf(R.string.day, R.string.important, R.string.planned)
            val second = listOf(R.string.all_tasks, R.string.overdue, R.string.completed)
            for (row in listOf(first, second)) {
                Assert.assertEquals(1, row.map { top(nav(it)) }.distinct().size)
            }
            Assert.assertTrue(top(nav(first.first())) < top(nav(second.first())))
            ui.waitUntil(5000) { ui.onAllNodesWithText(tags.first().title).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithTag("menuTags").performTouchInput { swipeUp() }
            ui.onNodeWithTag("menuTags").performScrollToNode(hasText(tags.last().title))
            nav(R.string.more_views).performClick()
            for (id in listOf(R.string.not_todo, R.string.untagged, R.string.suggestions)) nav(id).assertIsDisplayed()
            back()
            nav(R.string.suggestions).assertDoesNotExist()
            nav(R.string.more_views).performClick()
            nav(R.string.untagged).performClick()
            ui.onNodeWithTag("tasks").assertIsDisplayed()
            back()
            ui.waitUntil(5000) { nav(R.string.more_views).isDisplayed() }
            nav(R.string.more_views).assertIsDisplayed()
            fun task(i: Int) = ui.onNodeWithText(tasks[i].title)
            fun open(id: Int) {
                nav(id).performClick()
                ui.waitUntil(5000) { ui.onAllNodesWithText(tasks.last().title).fetchSemanticsNodes().isNotEmpty() }
            }
            open(R.string.all_tasks)
            ui.onNodeWithText("Select").assertDoesNotExist()
            ui.onNodeWithText("选择").assertDoesNotExist()
            move(task(0), task(2))
            ui.waitUntil(5000) { task(2).isDisplayed() && task(0).isDisplayed() && top(task(0)) > top(task(2)) }
            Assert.assertTrue(top(task(1)) < top(task(2)))
            back()
            open(R.string.important)
            Assert.assertTrue(top(task(0)) < top(task(1)) && top(task(1)) < top(task(2)))
            ui.activityRule.scenario.recreate()
            open(R.string.all_tasks)
            ui.waitUntil(5000) { task(2).isDisplayed() && task(0).isDisplayed() && top(task(0)) > top(task(2)) }
            val reopened = Repo(ui.activity)
            try {
                runBlocking {
                    Assert.assertEquals(tasks, tasks.map { reopened.store.get(it.id) })
                    Assert.assertTrue(reopened.store.pending().isEmpty())
                    Assert.assertEquals(listOf(tasks[1].id, tasks[2].id, tasks[0].id),
                        json.decodeFromString<List<String>>(reopened.store.meta(key)!!).take(3))
                }
            } finally { reopened.db.close() }
            task(0).performClick()
            fun handle(name: String) = ui.onNodeWithContentDescription(label(R.string.reorder) + " " + name)
            handle("beta").performScrollTo()
            move(handle("alpha"), handle("beta"))
            Assert.assertTrue(top(handle("alpha")) > top(handle("beta")))
            nav(R.string.save).performClick()
            ui.waitUntil(5000) {
                runBlocking { repo.store.get(tasks[0].id)?.steps == tasks[0].steps.reversed() }
            }
            task(1).performTouchInput { swipeRight() }
            ui.waitUntil(5000) { runBlocking { repo.store.get(tasks[1].id)?.myDayDate != null } }
        } finally {
            runBlocking {
                repo.db.withTransaction {
                    (tasks + tags).forEach { repo.store.put(it.copy(deletedAt = java.time.Instant.now().toString())) }
                    repo.store.set(Meta(key, before ?: "[]"))
                    repo.store.set(Meta(important, other ?: "[]"))
                }
            }
            repo.db.close()
        }
    }
}

class HistoryTest {
    @get:org.junit.Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test
    fun expandCompleteAndReturn() {
        val repo = Repo(ui.activity)
        fun label(id: Int) = ui.activity.getString(id)
        fun back() = InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        val today = java.time.LocalDate.now()
        val title = "Daily " + uid()
        val first = runBlocking {
            repo.init()
            Item(
                title = title, listId = repo.store.meta("inbox")!!,
                dueDate = today.minusDays(3).toString(), recurrence = Rule("daily"),
            ).also { repo.write(it) }
        }
        try {
            ui.onNodeWithText(label(R.string.overdue)).performClick()
            ui.waitUntil(5000) { ui.onAllNodesWithText(title).fetchSemanticsNodes().size == 1 }
            ui.onNodeWithText(title).performClick()
            val middle = today.minusDays(2).toString()
            val child = ui.onNodeWithText(middle, substring = true)
            Assert.assertTrue(child.fetchSemanticsNode().boundsInRoot.left >
                ui.onNodeWithText(title).fetchSemanticsNode().boundsInRoot.left)
            child.performClick()
            ui.onNodeWithText(label(R.string.task_details)).assertExists()
            back()
            ui.onNodeWithText(middle, substring = true).assertExists()
            ui.onNodeWithContentDescription("${label(R.string.done)} $title $middle").performClick()
            ui.waitUntil(5000) { ui.onAllNodesWithText(middle, substring = true).fetchSemanticsNodes().isEmpty() }
            back()
            ui.onNodeWithText(label(R.string.completed)).performClick()
            ui.waitUntil(5000) { ui.onAllNodesWithTag("tasks").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithTag("tasks").performScrollToNode(hasText(title))
            ui.onNodeWithText(title).performClick()
            val completed = hasText(middle, substring = true) and hasText(label(R.string.completed_on), substring = true)
            ui.onNodeWithTag("tasks").performScrollToNode(completed)
            val position = ui.onNode(completed).fetchSemanticsNode().boundsInRoot.top
            ui.onNode(completed).performTouchInput { longClick() }
            Assert.assertEquals(position, ui.onNode(completed).fetchSemanticsNode().boundsInRoot.top)
            runBlocking {
                val rows = repo.store.all().filter { it.series == first.id }
                Assert.assertEquals(4, rows.size)
                Assert.assertEquals(middle, rows.single { it.completed }.dueDate)
            }
        } finally {
            runBlocking { repo.store.all().filter { it.series == first.id }.forEach { repo.write(it, "delete") } }
            repo.db.close()
        }
    }
}

class AdvanceTest {
    @Test
    fun queueAndTombstones() = runBlocking {
        val c = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = Repo(c, uid())
        val list = uid()
        val now = java.time.Instant.parse("2026-12-24T01:00:00Z")
        val first = Item(title = "Daily", listId = list, dueDate = "2026-12-21",
            recurrence = Rule("daily", timeZone = "UTC"), version = 4)
        try {
            repo.store.put(Item(list, "Shared", list, "list"))
            repo.store.put(first)
            repo.advance(now)
            repo.store.set(Meta("roles", """{"$list":"viewer"}"""))
            repo.advance(now)
            Assert.assertTrue(repo.store.pending().isEmpty())
            repo.store.set(Meta("roles", """{"$list":"editor"}"""))
            repo.advance(now)
            repo.advance(now)
            val queue = repo.store.pending()
            Assert.assertEquals(listOf(first.id, derived(first.id, "1"), derived(first.id, "2")),
                queue.map { it.entityId })
            Assert.assertTrue(queue.all { it.operation == "advance" && it.body.contains("\"patch\":{}") })
            Assert.assertEquals(first, repo.store.get(first.id))
            val imported = first.copy(id = uid())
            repo.store.put(imported)
            repo.store.put(imported.successor(now, true)!!.copy(id = uid(), deletedAt = now.toString()))
            repo.advance(now)
            Assert.assertEquals(queue, repo.store.pending())
        } finally {
            repo.db.close()
            c.deleteDatabase("nordo-${repo.workspace}.db")
        }
    }
}

class ConnectedTest {
    @Test
    fun loginAndPush() {
        val args = InstrumentationRegistry.getArguments()
        val base = args.getString("base")
        Assume.assumeNotNull(base)
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val prefsName = "login-test-" + uid()
        val context =
            object : android.content.ContextWrapper(target) {
                override fun getSharedPreferences(name: String, mode: Int) =
                    super.getSharedPreferences(if (name == "workspaces") prefsName else name, mode)
            }
        runBlocking {
            suspend fun signIn() = login(context, base!!, "tester", args.getString("pass")!!)
            val local = Repo(context)
            local.init()
            val draft =
                Item(
                    title = "Local " + uid(),
                    listId = local.store.meta("inbox")!!,
                    myDayDate = java.time.LocalDate.now().toString(),
                    steps = listOf(Step(title = "First")),
                )
            val ws =
                try {
                    local.write(draft)
                    val first = signIn()
                    local.write(draft.copy(id = uid(), steps = listOf(Step(title = "First"))))
                    Assert.assertEquals(first, signIn())
                    first
                } finally {
                    local.db.close()
                }
            val repo = Repo(context, ws)
            try {
                val merged = repo.store.all().single { it.title == draft.title }
                Assert.assertEquals(draft.myDayDate, merged.myDayDate)
                Assert.assertEquals(draft.steps, merged.steps)
                val inbox = repo.store.meta("inbox")!!
                val t =
                    Item(
                        title = "Android integration",
                        listId = inbox,
                        myDayDate = java.time.LocalDate.now().toString(),
                    )
                repo.write(t)
                repo.sync()
                Assert.assertTrue(repo.store.pending().isEmpty())
                Assert.assertTrue(repo.store.get(t.id)!!.version > 0)
                Assert.assertEquals(t.myDayDate, repo.store.get(t.id)!!.myDayDate)
                val today = java.time.LocalDate.now()
                val daily = Item(
                    title = "Offline series", listId = inbox, recurrence = Rule("daily"),
                    dueDate = today.minusDays(3).toString(),
                    reminder = today.minusDays(3).atTime(9, 0).atZone(java.time.ZoneId.systemDefault())
                        .toInstant().toString(),
                )
                repo.write(daily)
                val middle = repo.store.get(derived(daily.id, "1"))!!
                repo.write(middle, "complete")
                repo.sync()
                Assert.assertTrue(repo.store.pending().isEmpty())
                Assert.assertTrue(repo.store.rejected().first().isEmpty())
                val rows = repo.store.all().filter { it.series == daily.id }
                Assert.assertEquals(4, rows.size)
                Assert.assertTrue(rows.all { it.version > 0 })
                Assert.assertEquals(middle.id, rows.single { it.completed }.id)
                Assert.assertEquals(today.toString(), rows.single { it.inMyDay(today.toString()) }.dueDate)
            } finally {
                repo.db.close()
            }
        }
    }
}

class CrossDeviceTest {
    @Test
    fun edit() {
        val args = InstrumentationRegistry.getArguments()
        val base = args.getString("base")!!
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        runBlocking {
            val ws =
                login(
                    context,
                    base,
                    "tester",
                    args.getString("pass")!!,
                )
            val repo = Repo(context, ws)
            try {
                val rows = repo.store.all().associateBy { it.title }
                val key = "taskOrder/v1/smart/all_tasks"
                val local = listOf("Order B", "Order C", "Order A").map { rows.getValue(it).id }
                repo.store.set(Meta(key, json.encodeToString(local)))
                Assert.assertTrue(repo.store.pending().isEmpty())
                val recurring = rows.getValue("Recurring")
                repo.write(recurring, "complete")
                repo.write(rows.getValue("Merge").copy(notes = "Android change"))
                repo.write(rows.getValue("Conflict").copy(title = "Android title"))
                repo.write(rows.getValue("Delete").copy(notes = "local edit"))
                repo.write(rows.getValue("Android").copy(important = true))
                Assert.assertEquals(5, repo.store.pending().size)
                // The host advances the scenario only after the offline transaction commits.
                val barrier = java.io.File(context.filesDir, "resume-sync")
                java.io.File(context.filesDir, "pending-ready").writeText("1")
                kotlinx.coroutines.withTimeout(45000) {
                    while (!barrier.exists()) kotlinx.coroutines.delay(100)
                }
                barrier.delete()
                repo.sync()
                val after = repo.store.all()
                Assert.assertTrue(repo.store.pending().isEmpty())
                Assert.assertEquals(2, after.count { it.title == "Recurring" })
                Assert.assertEquals(1, after.count { it.title == "Recurring" && !it.completed })
                Assert.assertEquals(
                    "Android change",
                    after.single { it.title == "Merge" && it.important }.notes,
                )
                Assert.assertTrue(after.any { it.title == "Web title" })
                Assert.assertFalse(after.any { it.title == "Delete" })
                Assert.assertTrue(after.single { it.title == "Web" }.important)
                val ordered = orderedIds(after.filter { it.title.startsWith("Order ") }.map { it.id },
                    json.decodeFromString<List<String>>(repo.store.meta(key)!!))
                Assert.assertEquals(local, ordered)
                for (id in local) Assert.assertEquals(rows.values.single { it.id == id }, after.single { it.id == id })
            } finally {
                repo.db.close()
            }
        }
    }
}

class NativeTest {
    @Test
    fun alarmPostsAndCompletes() {
        val c = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = c.getSystemService(android.app.NotificationManager::class.java)
        runBlocking {
            val repo = Repo(c)
            try {
                repo.init()
                val t =
                    Item(
                        title = "Reminder integration",
                        listId = repo.store.meta("inbox")!!,
                        reminder = java.time.Instant.now().plusSeconds(3).toString(),
                    )
                repo.write(t)
                kotlinx.coroutines.withTimeout(30000) {
                    while (manager.activeNotifications.none { it.tag == t.id }) kotlinx.coroutines
                        .delay(100)
                }
                val alert = manager.activeNotifications.single { it.tag == t.id }
                Assert.assertEquals(2, alert.notification.actions.size)
                alert.notification.actions.first().actionIntent.send()
                kotlinx.coroutines.withTimeout(5000) {
                    while (repo.store.get(t.id)?.completed != true) kotlinx.coroutines.delay(100)
                }
                Assert.assertFalse(manager.activeNotifications.any { it.tag == t.id })
                val widgets = android.appwidget.AppWidgetManager.getInstance(c).installedProviders
                Assert.assertTrue(
                    widgets.any { it.provider.className == WidgetReceiver::class.java.name }
                )
            } finally {
                repo.db.close()
            }
        }
    }
}

class VolumeTest {
    @Test
    fun tenThousand() {
        val c = InstrumentationRegistry.getInstrumentation().targetContext
        val db = androidx.room.Room.inMemoryDatabaseBuilder(c, Local::class.java).build()
        runBlocking {
            val ids = List(100) { uid() }
            val tasks =
                List(10000) { i ->
                    Item(
                        title = "Task $i",
                        listId = ids[i % 100],
                        steps = listOf(Step(title = "one"), Step(title = "two")),
                    )
                }
            db.withTransaction {
                ids.forEach { id -> db.store().put(Item(id, "List", id, "list")) }
            }
            val dao = db.store()
            db.withTransaction { tasks.forEach { dao.put(it) } }
            val ms = mutableListOf<Long>()
            repeat(20) { i ->
                val start = System.nanoTime()
                val t = tasks[i]
                db.withTransaction { dao.put(t.copy(important = true)) }
                Assert.assertTrue(dao.get(t.id)!!.important)
                ms.add((System.nanoTime() - start) / 1000)
            }
            val start = System.nanoTime()
            val all = dao.all().filter { it.entityType == "task" }
            val fullMs = (System.nanoTime() - start) / 1000000
            val firstPage = System.nanoTime()
            Assert.assertEquals(
                100,
                dao.tasks(null, null, null, false, false, "", 100).first().size,
            )
            android.util.Log.i(
                "NordoBenchmark",
                "first page=" + (System.nanoTime() - firstPage) / 1000000 + "ms",
            )
            Assert.assertEquals(10000, all.size)
            dao.set(Meta("source/" + ids.first(), "other"))
            dao.set(Meta("source/" + tasks[1].id, "other"))
            Assert.assertEquals(10100, dao.forLogin("other").size)
            Assert.assertEquals(9998, dao.forLogin("first").size)
            android.util.Log.i(
                "NordoBenchmark",
                "update+read p95=" + ms.sorted()[18] + "us full load=" + fullMs + "ms",
            )
        }
        db.close()
    }
}

class LoginDialogTest {
    @get:org.junit.Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test
    fun reopenWithoutPassword() {
        fun label(id: Int) = ui.activity.getString(id)
        ui.onNodeWithContentDescription(label(R.string.settings)).performClick()
        ui.onNodeWithText(label(R.string.server)).assertDoesNotExist()
        fun open() {
            ui.onNodeWithText(label(R.string.login)).performClick()
            ui.onNodeWithText(label(R.string.register)).assertDoesNotExist()
        }
        open()
        ui.onNodeWithText(label(R.string.server)).performTextReplacement("https://example.test")
        ui.onNodeWithText(label(R.string.username)).performTextReplacement("example")
        ui.onNodeWithText(label(R.string.password)).performTextInput("temporary")
        ui.onNodeWithText(label(R.string.cancel)).performClick()
        open()
        ui.onNodeWithText("https://example.test").assertExists()
        ui.onNodeWithText("example").assertExists()
        ui.onNode(
                hasText(label(R.string.login)) and
                    hasClickAction() and
                    hasAnyAncestor(isDialog()) and
                    !isEnabled()
            )
            .assertExists()
    }
}
