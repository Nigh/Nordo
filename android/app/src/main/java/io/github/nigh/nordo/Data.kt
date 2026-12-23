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
    val monthDay: Int = 0,
    val weekdays: List<Int> = emptyList(),
    val lastDayOfMonth: Boolean = false,
    val basis: String = "scheduled",
    val timeZone: String = ZoneId.systemDefault().id,
    val endDate: String? = null,
) {
    fun next(date: String, at: Instant): String? {
        require(interval in 1..999 && weekdays.all { it in 1..7 })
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
                val anchor = if (monthDay > 0) monthDay else d.dayOfMonth
                d = d.plusMonths(if (frequency == "yearly") 12 * n else n)
                d =
                    d.withDayOfMonth(
                        if (lastDayOfMonth) d.lengthOfMonth() else minOf(anchor, d.lengthOfMonth())
                    )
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
data class Step(val id: String = uid(), val title: String, val completed: Boolean = false)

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
    val steps: List<Step> = emptyList(),
    val version: Long = 0,
    val deletedAt: String? = null,
    val taskId: String? = null,
    val inbox: Boolean = false,
    val color: String = "",
    val icon: String = "",
    val group: String = "",
)

class Types {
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

    @Query(
        """
        SELECT * FROM items WHERE entityType='task' AND deletedAt IS NULL
        AND listId IN (SELECT id FROM items WHERE entityType='list' AND deletedAt IS NULL)
        AND (:list IS NULL OR listId=:list)
        AND (:day IS NULL OR myDayDate=:day)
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
    ): Flow<List<Item>>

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
        "SELECT * FROM items WHERE entityType='task' AND NOT EXISTS(SELECT 1 FROM meta WHERE name='shown/'||items.id AND value=items.reminder) AND listId IN (SELECT id FROM items WHERE entityType='list' AND deletedAt IS NULL) AND reminder IS NOT NULL AND completed=0 AND deletedAt IS NULL ORDER BY reminder LIMIT 1"
    )
    suspend fun alarm(): Item?

    @Upsert suspend fun put(item: Item)

    @Insert suspend fun queue(p: Pending)

    @Query("SELECT * FROM pending WHERE error IS NULL ORDER BY seq")
    suspend fun pending(): List<Pending>

    @Query("SELECT * FROM pending WHERE error IS NOT NULL ORDER BY seq")
    fun rejected(): Flow<List<Pending>>

    @Query("UPDATE pending SET body=:body WHERE seq=:seq")
    suspend fun replaceBody(seq: Long, body: String)

    @Query("DELETE FROM pending WHERE entityId=:id") suspend fun purge(id: String)

    @Query("DELETE FROM pending WHERE seq=:seq") suspend fun ack(seq: Long)

    @Query("UPDATE pending SET error=:error WHERE seq=:seq")
    suspend fun reject(seq: Long, error: String)

    @Query("SELECT value FROM meta WHERE name=:key") suspend fun meta(key: String): String?

    @Upsert suspend fun set(meta: Meta)

    @Query("DELETE FROM items") suspend fun clear()
}

@Database(entities = [Item::class, Pending::class, Meta::class], version = 2, exportSchema = false)
@TypeConverters(Types::class)
abstract class Local : RoomDatabase() {
    abstract fun store(): Store
}

class Repo(val context: Context, val workspace: String = "local") {
    val db =
        Room.databaseBuilder(context.applicationContext, Local::class.java, "nordo-$workspace.db")
            .addMigrations(
                object : Migration(1, 2) {
                    override fun migrate(db: SupportSQLiteDatabase) {
                        db.execSQL("ALTER TABLE items ADD COLUMN taskId TEXT")
                    }
                }
            )
            .build()
    val store = db.store()

    suspend fun init() = db.withTransaction {
        if (store.meta("inbox") == null && workspace == "local") {
            val id = uid()
            store.put(Item(id, "Inbox", id, "list", inbox = true))
            store.set(Meta("inbox", id))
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
                    json.decodeFromJsonElement<Item>(
                        JsonObject(json.encodeToJsonElement(old).jsonObject + edited)
                    )
                } else input
            if (old?.deletedAt != null && op != "restore") return@withTransaction
            val now = Instant.now()
            val current = old ?: item
            val updated =
                when (op) {
                    "complete" -> current.copy(completed = true, completedAt = now.toString())
                    "reopen" -> current.copy(completed = false, completedAt = null)
                    "delete" -> current.copy(deletedAt = now.toString())
                    "restore" -> current.copy(deletedAt = null)
                    else -> item
                }
            store.put(updated)
            if (op == "complete" && old?.completed != true && item.recurrence != null) {
                val series = item.recurrenceId ?: item.id
                val seq = (item.sequence.toInt() + 1).toString()
                val id = derived(series, seq)
                val date = item.recurrence.next(requireNotNull(item.dueDate), now)
                if (date != null && store.get(id) == null) {
                    val rem =
                        item.reminder?.let {
                            Instant.parse(it)
                                .atZone(ZoneId.of(item.recurrence.timeZone))
                                .plusDays(
                                    LocalDate.parse(date).toEpochDay() -
                                        LocalDate.parse(item.dueDate).toEpochDay()
                                )
                                .toInstant()
                                .toString()
                        }
                    store.put(
                        item.copy(
                            id = id,
                            completed = false,
                            completedAt = null,
                            version = 0,
                            dueDate = date,
                            myDayDate = null,
                            recurrenceId = series,
                            sequence = seq,
                            reminder = rem,
                            steps =
                                item.steps.mapIndexed { i, s ->
                                    s.copy(id = derived(id, i.toString()), completed = false)
                                },
                        )
                    )
                }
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
                            "sortKey",
                            "listId",
                        )
                    else listOf("title", "color", "icon", "group", "sortKey")
                val patch =
                    if (op == "complete") mapOf("completedAt" to src.getValue("completedAt"))
                    else src.filter { (k, v) -> k in keys && v != prev?.get(k) }
                if (op != "patch" || patch.isNotEmpty())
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
                                    put("patch", JsonObject(patch))
                                }
                                    .toString(),
                        )
                    )
                if (
                    item.entityType == "task" &&
                        (item.myDayDate != old?.myDayDate || item.reminder != old?.reminder)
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
                            myDayDate = item.myDayDate,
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
                                                before == null || before.myDayDate != item.myDayDate
                                            )
                                                put("myDayDate", item.myDayDate)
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
        if (op == "complete" || op == "delete" || input.reminder == null)
            context
                .getSystemService(android.app.NotificationManager::class.java)
                .cancel(input.id, 1)
        Alarm.schedule(context, this)
        if (Alarm.active(context) == workspace) refreshWidgets(context)
    }
}
