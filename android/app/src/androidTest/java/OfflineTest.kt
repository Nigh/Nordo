package io.github.nigh.nordo

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.*

class OfflineTest {
    @get:org.junit.Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test
    fun createThenReopen() {
        val title = "Read " + uid()
        ui.onNodeWithText(ui.activity.getString(R.string.add)).performTextInput(title)
        ui.waitUntil(10000) {
            ui.onAllNodes(hasText("+") and isEnabled()).fetchSemanticsNodes().size == 1
        }
        ui.onNodeWithText("+").performClick()
        ui.waitUntil(10000) { ui.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        ui.activityRule.scenario.recreate()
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
        ui.onNodeWithContentDescription(label(R.string.menu)).performClick()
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
