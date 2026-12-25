package io.github.nigh.nordo

import java.time.Instant
import kotlinx.serialization.json.*
import org.junit.*

class RuleTest {
    @Test
    fun localOrder() {
        val cases = json.parseToJsonElement(javaClass.getResource("/contract.json")!!.readText())
            .jsonObject.getValue("localOrder").jsonArray
        for (case in cases) {
            fun ids(name: String) = case.jsonObject.getValue(name).jsonArray.map { it.jsonPrimitive.content }
            Assert.assertEquals(ids("expected"), orderedIds(ids("base"), ids("saved")))
        }
        for (bad in listOf(null, "", "{", "[\"a\",1]", "[null]"))
            Assert.assertTrue(decodeOrder(bad).isEmpty())
        val ids = (1..101).map { "$it" }
        val moved = movedOrder(emptyList(), ids, "1", "100", true)!!
        Assert.assertEquals(ids.drop(1).take(99) + listOf("1", "101"), moved)
        Assert.assertEquals(ids, movedOrder(moved, moved, "1", "2", false))
        Assert.assertNull(movedOrder(ids, ids, "1", "2", false))
        Assert.assertNull(movedOrder(ids, ids, "1", "1", true))
        Assert.assertNull(movedOrder(ids, ids, "101", "101", true))
        Assert.assertNull(movedOrder(ids, ids, "1", "other", true))
        Assert.assertEquals(listOf("c", "hidden", "a", "b"),
            movedOrder(listOf("a", "hidden", "b"), listOf("a", "b", "c"), "c", "a", false))
    }

    @Test
    fun fixedRowsDivideSections() {
        val rows = "abcde".map { Item(id = "$it", title = "$it", listId = "l", tagIds = listOf("t")) }
        val saved = rows.reversed().map { it.id }
        for (fixed in listOf(rows[2].copy(tagIds = emptyList()), rows[2].copy(recurrenceId = "r"),
            rows[2].copy(completed = true))) {
            val sections = TaskSections(saved, "t", true)
            val ordered = sections.arrange(rows.take(2) + fixed + rows.takeLast(2))
            Assert.assertEquals("baced", ordered.joinToString("") { it.id })
            Assert.assertNull(sections.segments["c"])
            Assert.assertEquals(listOf("b", "a"), sections.segments["a"])
        }
    }

    @Test
    fun completionOrderUsesInstant() {
        fun done(id: String, time: String?) =
            Item(id = id, title = id, listId = "l", completed = true, completedAt = time)
        val a = done("a", "2026-01-01T04:00:00+04:00")
        val b = done("b", "2026-01-01T00:00:00Z")
        val c = done("c", "2025-12-31T23:30:00-01:00").copy(dueDate = "2000-01-01")
        val rows = listOf(done("e", null), b.copy(title = "changed"), done("d", "bad"), a, c)
        Assert.assertEquals("cabde", completedNewestFirst(rows).joinToString("") { it.id })
        val again = b.copy(completedAt = "2026-01-02T00:00:00Z")
        Assert.assertEquals(again, completedNewestFirst(listOf(c, a, again)).first())
    }

    @Test
    fun fixtures() {
        val data =
            json
                .parseToJsonElement(javaClass.getResource("/recurrence.json")!!.readText())
                .jsonArray
        Assert.assertTrue(data.size >= 6)
        for (v in data) {
            val f = v.jsonObject
            val next =
                json
                    .decodeFromJsonElement<Rule>(v)
                    .next(f.getValue("date").jsonPrimitive.content, Instant.EPOCH)
            Assert.assertEquals(f.getValue("next").jsonPrimitive.content, next)
        }
    }
}

class TransferTest {
    @Test
    fun roundTrip() {
        val inbox = uid()
        val t = Item(title = "hello, \"world\"", notes = "line\nnext", listId = inbox)
        val copy = decodeCsv(encodeCsv(listOf(t)), inbox).single()
        Assert.assertEquals(t.title, copy.title)
        Assert.assertEquals(t.notes, copy.notes)
        Assert.assertEquals(t.id, copy.id)
        Assert.assertTrue(runCatching { parseArchive("title\n\"unclosed", inbox) }.isFailure)
    }
}

class ContractTest {
    @Test
    fun scheduledHistory() {
        val fixture = json.parseToJsonElement(javaClass.getResource("/contract.json")!!.readText())
            .jsonObject.getValue("scheduledHistory").jsonObject
        fun date(key: String) = fixture.getValue(key).jsonPrimitive.content
        val now = Instant.parse(date("today") + "T00:30:00Z")
        val rule = Rule("daily", timeZone = "UTC")
        val first = Item(
            title = "Daily", listId = uid(), recurrence = rule, dueDate = date("first"),
            reminder = date("first") + "T00:05:00Z", doing = true, myDayDate = date("today"),
            steps = listOf(Step(title = "Reset", completed = true)),
        )
        val rows = generateSequence(first) { it.successor(now, advance = true) }.map {
            if (it.dueDate == date("complete")) it.copy(completed = true) else it
        }.toList()
        Assert.assertEquals(
            fixture.getValue("overdue").jsonArray.map { it.jsonPrimitive.content },
            rows.filter { !it.completed && it.dueDate!! < date("today") }.map { it.dueDate },
        )
        val active = rows.single { it.inMyDay(date("today"), java.time.ZoneOffset.UTC) }
        Assert.assertEquals(date("activeToday"), active.dueDate)
        Assert.assertEquals(first.id, active.series)
        Assert.assertFalse(active.steps.single().completed)
        Assert.assertFalse(active.copy(completed = true).inMyDay(date("today"), java.time.ZoneOffset.UTC))
        Assert.assertTrue(
            active.copy(completed = true, completedAt = now.toString())
                .inMyDay(date("today"), java.time.ZoneOffset.UTC)
        )
        Assert.assertFalse(
            active.copy(completed = true, completedAt = now.minusSeconds(86400).toString())
                .inMyDay(date("today"), java.time.ZoneOffset.UTC)
        )
        Assert.assertFalse(active.copy(notToDo = true).inMyDay(date("today"), java.time.ZoneOffset.UTC))
        Assert.assertFalse(active.inMyDay(date("today"), java.time.ZoneId.of("America/New_York")))
        Assert.assertTrue(first.copy(recurrence = null).inMyDay(date("today")))
        Assert.assertNull(rows[2].copy(recurrence = rule.copy(timeZone = "America/New_York"))
            .successor(now, advance = true))
        val fromCompletion = first.copy(recurrence = rule.copy(basis = "completed"))
        Assert.assertNull(fromCompletion.successor(now, advance = true))
        Assert.assertEquals("2026-12-25", fromCompletion.successor(now, advance = false)?.dueDate)
        Assert.assertNull(first.copy(recurrence = rule.copy(endDate = first.dueDate))
            .successor(now, advance = true))
    }

    @Test
    fun datesAndOperations() {
        val f =
            json.parseToJsonElement(javaClass.getResource("/contract.json")!!.readText()).jsonObject
        for (t in f.getValue("wallTimes").jsonArray) {
            fun v(k: String) = t.jsonObject.getValue(k).jsonPrimitive.content
            Assert.assertEquals(
                v("instant"),
                java.time.LocalDateTime.parse(v("wall"))
                    .atZone(java.time.ZoneId.of(v("zone")))
                    .toInstant()
                    .toString(),
            )
        }
        for (key in listOf("validDates", "invalidDates")) {
            for (d in f.getValue(key).jsonArray) Assert.assertEquals(
                key == "validDates",
                runCatching { java.time.LocalDate.parse(d.jsonPrimitive.content) }.isSuccess,
            )
        }
        val order = f.getValue("order").jsonArray.map { it.jsonPrimitive.content }
        Assert.assertEquals(order, order.reversed().sorted())
        for (op in f.getValue("operations").jsonArray) {
            val o = op.jsonObject
            val pending =
                Pending(
                    entityId = uid(),
                    operation = o.getValue("operation").jsonPrimitive.content,
                    body = o.toString(),
                )
            Assert.assertEquals(
                o.getValue("patch"),
                json.parseToJsonElement(pending.body).jsonObject["patch"],
            )
        }
    }
}
