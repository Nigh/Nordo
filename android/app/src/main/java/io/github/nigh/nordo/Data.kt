package io.github.nigh.nordo

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.*
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

fun uid() = UUID.randomUUID().toString()

val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

@Serializable
data class Rule(
    val frequency: String,
    val interval: Int = 1,
    val ordinal: Int = 0,
    val weekday: Int = 0,
    val month: Int = 0,
    val monthDay: Int = 0,
    val weekdays: List<Int> = emptyList(),
    val lastDayOfMonth: Boolean = false,
    val basis: String = "scheduled",
    val timeZone: String = ZoneId.systemDefault().id,
    val endDate: String? = null,
) {
    fun monthHit(d: LocalDate): LocalDate? {
        if (ordinal == 0)
            return d.withDayOfMonth(
                if (lastDayOfMonth) d.lengthOfMonth()
                else minOf(monthDay.takeIf { it > 0 } ?: d.dayOfMonth, d.lengthOfMonth())
            )
        require(ordinal in 1..5 || ordinal == -1)
        return d.with(
                java.time.temporal.TemporalAdjusters.dayOfWeekInMonth(
                    ordinal,
                    DayOfWeek.of(weekday),
                )
            )
            .takeIf { it.month == d.month }
    }

    fun first(start: LocalDate): LocalDate {
        var d = start
        when (frequency) {
            "weekdays" -> while (d.dayOfWeek.value > 5) d = d.plusDays(1)
            "weekly" ->
                if (weekdays.isNotEmpty()) {
                    require(weekdays.all { it in 1..7 })
                    while (d.dayOfWeek.value !in weekdays) d = d.plusDays(1)
                }
            "monthly",
            "yearly" -> {
                if (frequency == "yearly" && month > 0) d = d.withDayOfMonth(1).withMonth(month)
                while (true) {
                    require(d.year <= 9999)
                    monthHit(d)?.let { if (it >= start) return it }
                    d = d.plusMonths(if (frequency == "yearly") 12L else 1L)
                }
            }
        }
        return d
    }

    fun next(date: String, at: Instant): String? {
        require(
            interval in 1..999 && weekdays.all { it in 1..7 } && month in 0..12 && monthDay in 0..31
        )
        var d =
            if (basis == "completed") at.atZone(ZoneId.of(timeZone)).toLocalDate()
            else LocalDate.parse(date)
        val n = interval.toLong()
        when (frequency) {
            "daily" -> d = d.plusDays(n)
            "weekdays" ->
                repeat(interval) {
                    do {
                        d = d.plusDays(1)
                    } while (d.dayOfWeek.value > 5)
                }
            "weekly" ->
                if (weekdays.isEmpty()) d = d.plusWeeks(n)
                else {
                    do {
                        d = d.plusDays(1)
                        if (d.dayOfWeek.value == 1) d = d.plusWeeks(n - 1)
                    } while (d.dayOfWeek.value !in weekdays)
                }
            "monthly",
            "yearly" -> {
                val rule = if (monthDay == 0) copy(monthDay = d.dayOfMonth) else this
                if (frequency == "yearly" && month > 0) d = d.withDayOfMonth(1).withMonth(month)
                while (true) {
                    d = d.plusMonths(if (frequency == "yearly") 12 * n else n)
                    require(d.year <= 9999)
                    val hit = rule.monthHit(d) ?: continue
                    d = hit
                    break
                }
            }
            else -> error("frequency")
        }
        return d.toString().takeIf { endDate == null || it <= endDate }
    }
}

fun derived(series: String, key: String): String {
    val u = UUID.fromString(series)
    val digest = MessageDigest.getInstance("SHA-1")
    digest.update(
        ByteBuffer.allocate(16)
            .putLong(u.mostSignificantBits)
            .putLong(u.leastSignificantBits)
            .array()
    )
    val b = digest.digest(key.toByteArray())
    b[6] = (b[6].toInt() and 15 or 80).toByte()
    b[8] = (b[8].toInt() and 63 or 128).toByte()
    val buf = ByteBuffer.wrap(b)
    return UUID(buf.long, buf.long).toString()
}

@Serializable
data class Step(
    val id: String = uid(),
    val title: String,
    val completed: Boolean = false,
    val tagIds: List<String> = emptyList(),
)

@Serializable
@Entity(tableName = "items", indices = [Index("listId"), Index("dueDate")])
data class Item(
    @PrimaryKey val id: String = uid(),
    val title: String,
    val listId: String,
    val entityType: String = "task",
    val notes: String = "",
    val important: Boolean = false,
    val completed: Boolean = false,
    val completedAt: String? = null,
    val dueDate: String? = null,
    val dueTime: String? = null,
    val timeZone: String? = null,
    val reminder: String? = null,
    val myDayDate: String? = null,
    val sortKey: String = System.currentTimeMillis().toString(),
    val recurrence: Rule? = null,
    val recurrenceId: String? = null,
    val sequence: String = "0",
    val tagIds: List<String> = emptyList(),
    val doing: Boolean = false,
    val notToDo: Boolean = false,
    val steps: List<Step> = emptyList(),
    val version: Long = 0,
    val deletedAt: String? = null,
    val taskId: String? = null,
    val inbox: Boolean = false,
    val color: String = "",
    val icon: String = "",
    val group: String = "",
)

fun Item.inMyDay(today: String, zone: ZoneId = ZoneId.systemDefault()): Boolean =
    !notToDo && deletedAt == null &&
        if (recurrence == null) myDayDate == today || doing && !completed
        else reminder?.let {
            Instant.parse(it).atZone(zone).toLocalDate().toString() == today
        } == true && (!completed || completionInstant?.atZone(zone)?.toLocalDate()?.toString() == today)

val Item.series: String get() = recurrenceId ?: id

internal val Item.completionInstant: Instant?
    get() = completedAt?.let {
        try {
            Instant.parse(it)
        } catch (_: DateTimeException) {
            null
        }
    }

internal fun completedNewestFirst(tasks: List<Item>): List<Item> =
    tasks.map { it to it.completionInstant }
        .sortedWith(compareByDescending<Pair<Item, Instant?>> { it.second }.thenBy { it.first.id })
        .map { it.first }

internal fun decodeOrder(value: String?): List<String> {
    if (value == null) return emptyList()
    val ids = try {
        json.parseToJsonElement(value) as? JsonArray ?: return emptyList()
    } catch (_: IllegalArgumentException) {
        return emptyList()
    }
    return ids.map {
        if (it !is JsonPrimitive || !it.isString) return emptyList()
        it.content
    }
}

internal fun orderedIds(base: List<String>, saved: List<String>): List<String> {
    val remaining = base.toMutableSet()
    return buildList(base.size) {
        saved.filterTo(this) { remaining.remove(it) }
        addAll(remaining)
    }
}

// Keep hidden search hits, completed tasks and other sections in their original slots.
internal fun movedOrder(
    saved: List<String>,
    segment: List<String>,
    source: String,
    target: String,
    after: Boolean,
): List<String>? {
    val from = segment.indexOf(source)
    val to = segment.indexOf(target)
    if (from < 0 || to < 0 || from == to) return null
    val insert = to + (if (after) 1 else 0) - (if (from < to) 1 else 0)
    if (insert == from) return null
    val moved = segment.toMutableList()
    moved.add(insert, moved.removeAt(from))
    val slots = segment.toHashSet()
    val next = moved.iterator()
    return orderedIds(saved + segment, saved).map { if (it in slots) next.next() else it }
}

internal class TaskSections(
    saved: List<String>,
    private val tag: String?,
    private val history: Boolean,
) {
    private val rank = saved.distinct().withIndex().associate { it.value to it.index }
    val segments = mutableMapOf<String, List<String>>()

    fun arrange(tasks: List<Item>): List<Item> {
        val result = tasks.toMutableList()
        var start = 0
        for (i in 0..tasks.size) {
            val task = tasks.getOrNull(i)
            if (task != null && !task.completed && (tag == null || tag in task.tagIds) &&
                !(history && (task.recurrence != null || task.recurrenceId != null))) continue
            if (i - start > 1) {
                val run = result.subList(start, i)
                if (rank.isNotEmpty()) run.sortBy { rank[it.id] ?: Int.MAX_VALUE }
                val ids = run.map { it.id }
                for (id in ids) segments[id] = ids
            }
            start = i + 1
        }
        return result
    }
}

fun Item.successor(now: Instant, advance: Boolean): Item? {
    val rule = recurrence ?: return null
    if (completed || notToDo || deletedAt != null || advance && rule.basis != "scheduled") return null
    val due = dueDate ?: return null
    val zone = ZoneId.of(rule.timeZone)
    val date = rule.next(due, now) ?: return null
    if (advance && date > now.atZone(zone).toLocalDate().toString()) return null
    val seq = (sequence.toLong() + 1).toString()
    val childId = derived(series, seq)
    return copy(
        id = childId,
        version = 0,
        dueDate = date,
        completedAt = null,
        myDayDate = null,
        doing = false,
        recurrenceId = series,
        sequence = seq,
        reminder = reminder?.let {
            Instant.parse(it).atZone(zone)
                .plusDays(LocalDate.parse(date).toEpochDay() - LocalDate.parse(due).toEpochDay())
                .toInstant().toString()
        },
        steps = steps.mapIndexed { i, s ->
            s.copy(id = derived(childId, i.toString()), completed = false)
        },
    )
}

class Types {
    @TypeConverter fun tags(v: List<String>) = json.encodeToString(v)

    @TypeConverter fun decodeTags(v: String) = json.decodeFromString<List<String>>(v)

    @TypeConverter fun rule(v: Rule?) = v?.let { json.encodeToString(it) }

    @TypeConverter fun decodeRule(v: String?) = v?.let { json.decodeFromString<Rule>(it) }

    @TypeConverter fun steps(v: List<Step>) = json.encodeToString(v)

    @TypeConverter fun decodeSteps(v: String) = json.decodeFromString<List<Step>>(v)
}

@Entity
data class Pending(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    val mutationId: String = uid(),
    val entityId: String,
    val operation: String,
    val body: String,
    val error: String? = null,
)

@Entity data class Meta(@PrimaryKey val name: String, val value: String)

@Dao
interface Store {
    @Query("SELECT * FROM items WHERE entityType='list' AND deletedAt IS NULL ORDER BY sortKey,id")
    fun lists(): Flow<List<Item>>

    @Query("SELECT * FROM items WHERE entityType='tag' AND deletedAt IS NULL ORDER BY sortKey,id")
    fun tags(): Flow<List<Item>>

    @Query(
        """
        SELECT * FROM items WHERE entityType='task' AND deletedAt IS NULL
        AND listId IN (SELECT id FROM items WHERE entityType='list' AND deletedAt IS NULL)
        AND (:list IS NULL OR listId=:list)
        AND (:day IS NULL OR
            (recurrence IS NULL AND (myDayDate=:day OR (doing=1 AND completed=0))) OR
            (recurrence IS NOT NULL AND notToDo=0 AND reminder IS NOT NULL
             AND date(reminder,'localtime')=:day
             AND (completed=0 OR (completedAt IS NOT NULL AND date(completedAt,'localtime')=:day))))
        AND (:includeDropped OR notToDo=0)
        AND (:done IS NULL OR completed=:done)
        AND (:star=0 OR important=1)
        AND (:planned=0 OR dueDate IS NOT NULL)
        AND (:query='' OR instr(lower(title),lower(:query))>0 OR instr(lower(notes),lower(:query))>0 OR instr(lower(steps),lower(:query))>0)
        ORDER BY completed,sortKey,id LIMIT :limit
    """
    )
    fun tasks(
        list: String?,
        day: String?,
        done: Boolean?,
        star: Boolean,
        planned: Boolean,
        query: String,
        limit: Int,
        includeDropped: Boolean = true,
    ): Flow<List<Item>>

    // Include tombstones in the child lookup, even when import assigned a different UUID.
    @Query("""
        SELECT * FROM items WHERE entityType='task' AND recurrence IS NOT NULL
        AND completed=0 AND notToDo=0 AND deletedAt IS NULL
        AND listId IN (SELECT id FROM items WHERE entityType='list' AND deletedAt IS NULL)
        AND (coalesce(recurrenceId,id), cast(sequence AS INTEGER)+1) NOT IN
            (SELECT recurrenceId, cast(sequence AS INTEGER) FROM items WHERE recurrenceId IS NOT NULL)
    """)
    suspend fun tips(): List<Item>

    @Query("SELECT EXISTS(SELECT 1 FROM items WHERE recurrenceId=:series AND sequence=:seq)")
    suspend fun occurrenceExists(series: String, seq: String): Boolean

    @Query("SELECT * FROM items WHERE deletedAt IS NULL ORDER BY sortKey,id")
    suspend fun all(): List<Item>

    @Query(
        """SELECT i.* FROM items i JOIN items l ON l.id=i.listId
             WHERE i.deletedAt IS NULL AND l.deletedAt IS NULL AND l.entityType='list'
             AND NOT EXISTS (SELECT 1 FROM meta WHERE name IN ('source/'||i.id,'source/'||l.id) AND value!=:workspace)
             ORDER BY i.sortKey,i.id"""
    )
    suspend fun forLogin(workspace: String): List<Item>

    @Query("SELECT * FROM items WHERE id=:id") suspend fun get(id: String): Item?

    @Query(
        """SELECT * FROM items WHERE entityType='task'
        AND NOT EXISTS(SELECT 1 FROM meta WHERE name='shown/'||items.id AND value=items.reminder)
        AND listId IN (SELECT id FROM items WHERE entityType='list' AND deletedAt IS NULL)
        AND reminder IS NOT NULL AND notToDo=0 AND completed=0 AND deletedAt IS NULL
        AND (recurrence IS NULL OR date(reminder,'localtime') >= date('now','localtime'))
        ORDER BY reminder LIMIT 1"""
    )
    suspend fun alarm(): Item?

    @Upsert suspend fun put(item: Item)

    @Insert suspend fun queue(p: Pending)

    @Query("SELECT * FROM pending WHERE error IS NULL ORDER BY seq")
    suspend fun pending(): List<Pending>

    @Query("SELECT * FROM pending WHERE error IS NULL AND entityId=:id ORDER BY seq")
    suspend fun pendingFor(id: String): List<Pending>

    @Query("SELECT * FROM pending WHERE error IS NOT NULL ORDER BY seq")
    fun rejected(): Flow<List<Pending>>

    @Query("UPDATE pending SET body=:body WHERE seq=:seq")
    suspend fun replaceBody(seq: Long, body: String)

    @Query("DELETE FROM pending WHERE entityId=:id") suspend fun purge(id: String)

    @Query("DELETE FROM pending WHERE seq=:seq") suspend fun ack(seq: Long)

    @Query("UPDATE pending SET error=:error WHERE seq=:seq")
    suspend fun reject(seq: Long, error: String)

    @Query("SELECT value FROM meta WHERE name=:key") suspend fun meta(key: String): String?

    @Query("SELECT value FROM meta WHERE name=:key") fun observeOrder(key: String): Flow<String?>

    @Query("SELECT id FROM items WHERE entityType='task' AND deletedAt IS NULL")
    suspend fun taskIds(): List<String>

    @Upsert suspend fun set(meta: Meta)

    @Query("DELETE FROM items") suspend fun clear()
}

@Database(entities = [Item::class, Pending::class, Meta::class], version = 3, exportSchema = false)
@TypeConverters(Types::class)
abstract class Local : RoomDatabase() {
    abstract fun store(): Store
}

class Repo(val context: Context, val workspace: String = "local") {
    val db =
        Room.databaseBuilder(context.applicationContext, Local::class.java, "nordo-$workspace.db")
            .addMigrations(
                object : Migration(2, 3) {
                    override fun migrate(db: SupportSQLiteDatabase) {
                        db.execSQL("ALTER TABLE items ADD COLUMN tagIds TEXT NOT NULL DEFAULT '[]'")
                        db.execSQL("ALTER TABLE items ADD COLUMN doing INTEGER NOT NULL DEFAULT 0")
                        db.execSQL(
                            "ALTER TABLE items ADD COLUMN notToDo INTEGER NOT NULL DEFAULT 0"
                        )
                    }
                },
                object : Migration(1, 2) {
                    override fun migrate(db: SupportSQLiteDatabase) {
                        db.execSQL("ALTER TABLE items ADD COLUMN taskId TEXT")
                    }
                },
            )
            .build()
    val store = db.store()

    suspend fun init() = db.withTransaction {
        if (workspace == "local" && store.meta("tagUpgrade") == null) {
            val all = store.all()
            val inbox = store.meta("inbox")
            val tasks = all.filter { it.entityType == "task" }.groupBy { it.listId }
            val lists = all.filter { it.entityType == "list" && !it.inbox }
            val names = lists.groupingBy { it.title.trim().lowercase() }.eachCount()
            for (l in lists) {
                val personal =
                    inbox != null &&
                        store.meta("source/" + l.id) == null &&
                        names[l.title.trim().lowercase()] == 1
                val tag =
                    if (personal) l.copy(listId = requireNotNull(inbox), entityType = "tag")
                    else l.copy(id = derived(l.id, "legacy-tag"), entityType = "tag")
                store.put(tag)
                for (t in tasks[l.id].orEmpty()) store.put(
                    t.copy(listId = tag.listId, tagIds = listOf(tag.id))
                )
            }
            store.set(Meta("tagUpgrade", "1"))
        }
        if (store.meta("inbox") == null && workspace == "local") {
            val id = uid()
            store.put(Item(id, "Inbox", id, "list", inbox = true))
            store.set(Meta("inbox", id))
        }
    }

    private suspend fun saveChild(parent: Item, child: Item) {
        store.put(child)
        if (workspace == "local") store.meta("source/" + parent.id)?.let {
            store.set(Meta("source/" + child.id, it))
        }
    }

    suspend fun advance(now: Instant = Instant.now()) = db.withTransaction {
        val tips = store.tips()
        if (tips.isEmpty()) return@withTransaction
        val inbox = store.meta("inbox")
        val roles = store.meta("roles")?.let { json.parseToJsonElement(it).jsonObject }
        for (tip in tips) {
            if (workspace != "local") {
                val role = roles?.get(tip.listId)?.jsonPrimitive?.content
                if (role != "editor" && role != "owner" && !(role == null && tip.listId == inbox))
                    continue
            }
            var parent = tip
            while (true) {
                val child = parent.successor(now, advance = true) ?: break
                if (store.get(child.id) != null ||
                    (parent !== tip && store.occurrenceExists(parent.series, child.sequence))) break
                saveChild(parent, child)
                if (workspace != "local")
                    store.queue(
                        Pending(
                            entityId = parent.id,
                            operation = "advance",
                            body = buildJsonObject {
                                put("entityType", "task")
                                put("baseVersion", parent.version)
                                put("patch", JsonObject(emptyMap()))
                            }.toString(),
                        )
                    )
                parent = child
            }
        }
    }

    suspend fun write(input: Item, op: String = "patch", original: Item? = null) {
        db.withTransaction {
            val old = store.get(input.id)
            val originalValues = original?.let { json.encodeToJsonElement(it).jsonObject }
            val item =
                if (
                    originalValues != null &&
                        old != null &&
                        input.id == original?.id &&
                        op == "patch"
                ) {
                    val edited =
                        json.encodeToJsonElement(input).jsonObject.filter { (k, v) ->
                            v != originalValues[k]
                        }
                    val merged =
                        json.decodeFromJsonElement<Item>(
                            JsonObject(json.encodeToJsonElement(old).jsonObject + edited)
                        )
                    if ("tagIds" !in edited) merged
                    else
                        merged.copy(
                            tagIds =
                                ((old.tagIds - (original.tagIds - input.tagIds.toSet()).toSet()) +
                                        (input.tagIds - original.tagIds.toSet()))
                                    .distinct()
                        )
                } else input
            if (old?.deletedAt != null && op != "restore") return@withTransaction
            val now = Instant.now()
            val current = old ?: item
            require(op != "complete" || !current.notToDo)
            if (item.entityType == "tag" && op == "delete") {
                for (task in
                    store.all().filter { it.entityType == "task" && it.listId == item.listId }) {
                    val clean =
                        task.copy(
                            tagIds = task.tagIds - item.id,
                            steps = task.steps.map { it.copy(tagIds = it.tagIds - item.id) },
                        )
                    if (clean != task) store.put(clean)
                }
            }
            val updated =
                when (op) {
                    "complete" -> {
                        val todayLocal = now.atZone(ZoneId.systemDefault()).toLocalDate().toString()
                        val myDay = if (current.recurrence == null && current.doing && current.myDayDate != todayLocal)
                            todayLocal else current.myDayDate
                        current.copy(
                            completed = true,
                            doing = false,
                            myDayDate = myDay,
                            completedAt = now.toString(),
                        )
                    }
                    "reopen" -> current.copy(completed = false, completedAt = null)
                    "delete" -> current.copy(deletedAt = now.toString())
                    "restore" -> current.copy(deletedAt = null)
                    else -> if (item.notToDo) item.copy(doing = false) else item
                }
            if (old != null && old.listId != updated.listId && updated.entityType == "task")
                store.put(
                    updated.copy(
                        tagIds = emptyList(),
                        steps = updated.steps.map { it.copy(tagIds = emptyList()) },
                    )
                )
            else store.put(updated)
            if (op == "complete") current.successor(now, advance = false)?.let { child ->
                if (store.get(child.id) == null && !store.occurrenceExists(current.series, child.sequence))
                    saveChild(current, child)
            }
            if (workspace != "local") {
                val src = json.encodeToJsonElement(updated).jsonObject
                val prev = old?.let { json.encodeToJsonElement(it).jsonObject }
                val keys =
                    if (item.entityType == "task")
                        listOf(
                            "title",
                            "notes",
                            "important",
                            "dueDate",
                            "dueTime",
                            "timeZone",
                            "recurrence",
                            "steps",
                            "notToDo",
                            "tagIds",
                            "sortKey",
                            "listId",
                        )
                    else listOf("title", "color", "icon", "group", "sortKey", "listId")
                val patch =
                    if (op == "complete") mapOf("completedAt" to src.getValue("completedAt"))
                    else src.filter { (k, v) -> k in keys && v != prev?.get(k) }
                val changes = patch.toMutableMap()
                if (old != null && changes.remove("tagIds") != null) {
                    changes["addTags"] = json.encodeToJsonElement(item.tagIds - old.tagIds.toSet())
                    changes["removeTags"] =
                        json.encodeToJsonElement(old.tagIds - item.tagIds.toSet())
                }
                if (op != "patch" || changes.isNotEmpty())
                    store.queue(
                        Pending(
                            entityId = item.id,
                            operation = if (old == null) "create" else op,
                            body = buildJsonObject {
                                    put("entityType", item.entityType)
                                    put(
                                        "baseVersion",
                                        if (
                                            op == "patch" &&
                                                original?.id == item.id &&
                                                original.version > 0
                                        )
                                            original.version
                                        else current.version,
                                    )
                                    put("patch", JsonObject(changes))
                                }
                                    .toString(),
                        )
                    )
                if (
                    item.entityType == "task" &&
                        (updated.doing != (old?.doing ?: false) ||
                            updated.myDayDate != old?.myDayDate ||
                            item.reminder != old?.reminder)
                ) {
                    val pid = derived(item.id, requireNotNull(store.meta("user")))
                    val before = store.get(pid)
                    val pref =
                        Item(
                            pid,
                            "personal",
                            item.listId,
                            "personal",
                            taskId = item.id,
                            version = before?.version ?: 0,
                            myDayDate = updated.myDayDate,
                            doing = updated.doing,
                            reminder = item.reminder,
                        )
                    store.put(pref)
                    store.queue(
                        Pending(
                            entityId = pid,
                            operation = if (before == null) "create" else "patch",
                            body = buildJsonObject {
                                    put("entityType", "personal")
                                    put("baseVersion", pref.version)
                                    put(
                                        "patch",
                                        buildJsonObject {
                                            if (before == null) {
                                                put("listId", item.listId)
                                                put("title", "personal")
                                                put("taskId", item.id)
                                            }
                                            if (
                                                before == null || before.myDayDate != updated.myDayDate
                                            )
                                                put("myDayDate", updated.myDayDate)
                                            if (before?.doing != updated.doing)
                                                put("doing", updated.doing)
                                            if (before == null || before.reminder != item.reminder)
                                                put("reminder", item.reminder)
                                        },
                                    )
                                }
                                    .toString(),
                        )
                    )
                }
            }
        }
        if (input.recurrence != null && op != "delete") advance()
        if (op == "complete" || op == "delete" || input.notToDo || input.reminder == null)
            context
                .getSystemService(android.app.NotificationManager::class.java)
                .cancel(input.id, 1)
        Alarm.schedule(context, this)
        if (Alarm.active(context) == workspace) refreshWidgets(context)
    }
}
