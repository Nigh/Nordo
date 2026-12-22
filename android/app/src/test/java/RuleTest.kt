package io.github.nigh.nordo

import java.time.Instant
import kotlinx.serialization.json.*
import org.junit.*

class RuleTest {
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
