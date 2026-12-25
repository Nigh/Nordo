package io.github.nigh.nordo

import android.content.Context
import android.security.keystore.*
import android.util.Base64
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.room.withTransaction
import androidx.work.*
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.sse.*

private val client by lazy { OkHttpClient.Builder().followRedirects(false).build() }
private val syncLock = Mutex()

private fun cipher(ws: String, iv: ByteArray? = null): Cipher {
    val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    val key =
        ks.getKey(ws, null)
            ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
                init(
                    KeyGenParameterSpec.Builder(
                            ws,
                            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                        )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build()
                )
                generateKey()
            }
    return Cipher.getInstance("AES/GCM/NoPadding").apply {
        if (iv == null) init(Cipher.ENCRYPT_MODE, key)
        else init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
    }
}

private fun api(url: String, token: String = "", body: JsonElement? = null): JsonElement {
    require(
        url.startsWith("https://") ||
            (BuildConfig.DEBUG && android.net.Uri.parse(url).host == "127.0.0.1")
    )
    val request =
        Request.Builder().url(url).header("X-Nordo", "1").header("X-Nordo-Client", "android")
    if (token.isNotEmpty()) request.header("Authorization", "Bearer $token")
    if (body != null) request.post(body.toString().toRequestBody("application/json".toMediaType()))
    return client.newCall(request.build()).execute().use {
        if (it.code == 410) throw Stale()
        check(it.isSuccessful)
        json.parseToJsonElement(it.body!!.string())
    }
}

private class Stale : Exception()
private class UpgradeRequired : Exception()

private fun JsonObject.text(k: String) = getValue(k).jsonPrimitive.content

internal suspend fun login(
    c: Context,
    url: String,
    name: String,
    pass: String,
): String =
    withContext(Dispatchers.IO) {
        val base = url.trim().trimEnd('/') + "/api/v1/"
        val prefs = c.getSharedPreferences("workspaces", 0)
        val device =
            prefs.getString("device", null)
                ?: uid().also { prefs.edit().putString("device", it).commit() }
        require(api(base + "info").jsonObject.text("api") == "1")
        val auth =
            api(
                    base + "auth/login",
                    body =
                        buildJsonObject {
                            put("username", name)
                            put("password", pass)
                            put("deviceId", device)
                        },
                )
                .jsonObject
        val ws = derived(auth.text("id"), base)
        val crypt = cipher(ws)
        val enc =
            Base64.encodeToString(
                crypt.iv + crypt.doFinal(auth.text("token").toByteArray()),
                Base64.NO_WRAP,
            )
        check(
            prefs
                .edit()
                .putString(ws, enc)
                .putString("$ws-url", base)
                .putString("$ws-name", name.trim())
                .commit()
        )
        val repo = Repo(c, ws)
        try {
            repo.store.set(Meta("user", auth.text("id")))
            val merge =
                synchronized(prefs) {
                    if (!prefs.contains("localOwner")) {
                        check(prefs.edit().putString("localOwner", ws).commit())
                    }
                    prefs.getString("localOwner", null) == ws
                }
            if (merge) {
                val local = Repo(c)
                try {
                    local.init()
                    val body = json.encodeToJsonElement(Archive(items = local.store.forLogin(ws)))
                    api(base + "import/preview?mode=login", auth.text("token"), body)
                    api(base + "import?mode=login", auth.text("token"), body)
                } finally {
                    local.db.close()
                }
            }
            repo.sync()
        } finally {
            repo.db.close()
        }
        scheduleSync(c)
        ws
    }

private fun scheduleSync(c: Context) {
    val req =
        PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            )
            .build()
    WorkManager.getInstance(c)
        .enqueueUniquePeriodicWork("nordo", ExistingPeriodicWorkPolicy.UPDATE, req)
}

suspend fun Repo.sync() =
    withContext(Dispatchers.IO) {
        syncLock.withLock {
            val prefs = context.getSharedPreferences("workspaces", 0)
            val (base, token) = credentials()
            val device = prefs.getString("device", null)!!
            var cursor = store.meta("cursor")
            val state = api(base + "sync/state", token).jsonObject
            store.set(Meta("roles", state["roles"]?.toString() ?: "{}"))
            var queue = store.pending()
            if (queue.isNotEmpty()) {
                if (state["tagVersion"]?.jsonPrimitive?.content != "1" ||
                    (queue.any { it.operation == "advance" } &&
                        state["advanceVersion"]?.jsonPrimitive?.content != "1"))
                    throw UpgradeRequired()
                if (cursor != null && state.text("epoch") != cursor.substringBefore(".")) {
                    db.withTransaction { queue.forEach { store.reject(it.seq, "epoch") } }
                    queue = emptyList()
                    cursor = null
                }
            }
            val versions = mutableMapOf<String, Long>()
            for (p in queue) {
                val body = json.parseToJsonElement(p.body).jsonObject
                val m = buildJsonObject {
                    body.forEach { (k, v) -> put(k, v) }
                    versions[p.entityId]?.let { put("baseVersion", it) }
                    put("deviceId", device)
                    put("mutationId", p.mutationId)
                    put("entityId", p.entityId)
                    put("operation", p.operation)
                }
                store.replaceBody(p.seq, m.toString())
                val result =
                    api(
                            base + "sync/push",
                            token,
                            buildJsonObject { put("mutations", JsonArray(listOf(m))) },
                        )
                        .jsonArray
                        .first()
                        .jsonObject
                if (result.containsKey("error") || result["conflicts"]!!.jsonObject.isNotEmpty()) {
                    if (result["status"]?.jsonPrimitive?.int == 403) store.ack(p.seq)
                    else store.reject(p.seq, result.toString())
                    cursor = null
                } else {
                    versions[p.entityId] =
                        result.getValue("entity").jsonObject.text("version").toLong()
                    db.withTransaction {
                        store.ack(p.seq)
                        val version = versions.getValue(p.entityId)
                        store.get(p.entityId)?.let { store.put(it.copy(version = version)) }
                        for (later in store.pendingFor(p.entityId)) {
                            val draft = json.parseToJsonElement(later.body).jsonObject
                            if (!draft.containsKey("mutationId"))
                                store.replaceBody(
                                    later.seq,
                                    JsonObject(draft + ("baseVersion" to JsonPrimitive(version)))
                                        .toString(),
                                )
                        }
                    }
                }
            }
            do {
                val page =
                    try {
                        api(
                                base + "sync/" + (cursor?.let { "pull?cursor=$it" } ?: "snapshot"),
                                token,
                            )
                            .jsonObject
                    } catch (_: Stale) {
                        cursor = null
                        api(base + "sync/snapshot", token).jsonObject
                    }
                db.withTransaction {
                    val pending = store.pending().map { it.entityId }.toSet()
                    if (cursor == null) {
                        val old = store.all().associateBy { it.id }
                        val visible =
                            page
                                .getValue("changes")
                                .jsonArray
                                .map { it.jsonObject.text("listId") }
                                .toSet()
                        store.clear()
                        old.values
                            .filter { it.listId !in visible && it.listId !in pending }
                            .forEach { store.purge(it.id) }
                        pending.forEach { id ->
                            old[id]
                                ?.takeIf { it.listId in visible || it.listId in pending }
                                ?.let { store.put(it) }
                        }
                    }
                    for (v in page.getValue("changes").jsonArray) {
                        val t = json.decodeFromJsonElement<Item>(v)
                        if (t.id !in pending) {
                            if (t.inbox) store.set(Meta("inbox", t.id))
                            if (t.entityType == "task") {
                                val pref =
                                    store.get(derived(t.id, requireNotNull(store.meta("user"))))
                                store.put(
                                    t.copy(
                                        doing = pref?.doing == true && !t.completed && !t.notToDo,
                                        myDayDate = pref?.myDayDate,
                                        reminder = pref?.reminder,
                                    )
                                )
                            } else {
                                store.put(t)
                                t.taskId?.let { id ->
                                    store.get(id)?.let {
                                        store.put(
                                            it.copy(
                                                doing = t.doing && !it.completed && !it.notToDo,
                                                myDayDate = t.myDayDate,
                                                reminder = t.reminder,
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                    cursor = page.text("cursor")
                    store.set(Meta("cursor", cursor!!))
                }
            } while (page.getValue("more").jsonPrimitive.boolean)
            advance()
            store.set(Meta("lastSync", java.time.Instant.now().toString()))
            Alarm.schedule(context, this@sync)
            if (Alarm.active(context) == workspace) refreshWidgets(context)
        }
    }

class SyncWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        val ws = Alarm.active(applicationContext)
        if (ws == "local") return Result.success()
        val repo = Repo(applicationContext, ws)
        return try {
            repo.sync()
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        } finally {
            repo.db.close()
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun Connection(
    repo: Repo,
    close: () -> Unit,
    switch: (String) -> Unit,
    dynamic: Boolean,
    setDynamic: (Boolean) -> Unit,
) {
    val prefs = repo.context.getSharedPreferences("workspaces", 0)
    val localMode = repo.workspace == "local"
    val paused = prefs.getString("paused", null)?.takeIf { prefs.contains(it) }
    var signingIn by remember { mutableStateOf(false) }
    fun pauseAccount() {
        prefs.edit().putString("paused", repo.workspace).apply()
        WorkManager.getInstance(repo.context).cancelUniqueWork("nordo")
        switch("local")
    }
    var invite by remember { mutableStateOf("") }
    var message by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var last by remember { mutableStateOf("") }
    LaunchedEffect(repo) { last = repo.store.meta("lastSync") ?: "" }
    DetailPage(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.settings)) },
        text = {
            Column(
                Modifier.fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.account_sync),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (message != 0)
                    Text(stringResource(message), color = MaterialTheme.colorScheme.primary)
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val account = if (localMode) paused else repo.workspace
                        if (localMode) Text(stringResource(R.string.local))
                        if (account != null) {
                            Text(
                                prefs.getString("$account-name", null).orEmpty(),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                prefs
                                    .getString("$account-url", null)
                                    .orEmpty()
                                    .removeSuffix("/api/v1/"),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        if (localMode)
                            Button(
                                {
                                    if (paused == null) signingIn = true
                                    else {
                                        scheduleSync(repo.context)
                                        switch(paused)
                                    }
                                },
                                Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    stringResource(
                                        if (paused == null) R.string.login
                                        else R.string.resume_account
                                    )
                                )
                            }
                        else {
                            if (last.isNotBlank()) {
                                val time = runCatching {
                                    java.text.DateFormat.getDateTimeInstance(
                                            java.text.DateFormat.MEDIUM,
                                            java.text.DateFormat.SHORT,
                                        )
                                        .format(java.util.Date.from(java.time.Instant.parse(last)))
                                }
                                    .getOrDefault(last)
                                Text(
                                    stringResource(R.string.last_sync) + " · " + time,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton({
                                    scope.launch {
                                        message =
                                            try {
                                                repo.sync()
                                                last = repo.store.meta("lastSync").orEmpty()
                                                R.string.synced
                                            } catch (_: UpgradeRequired) {
                                                R.string.upgrade
                                            } catch (_: Exception) {
                                                R.string.failed
                                            }
                                    }
                                }) {
                                    Text(stringResource(R.string.sync_now))
                                }
                                TextButton({
                                    scope.launch {
                                        try {
                                            repo.sync()
                                            require(repo.store.pending().isEmpty())
                                            repo.remote("auth/logout", buildJsonObject {})
                                            WorkManager.getInstance(repo.context)
                                                .cancelUniqueWork("nordo")
                                            repo.context
                                                .getSharedPreferences("workspaces", 0)
                                                .edit()
                                                .remove(repo.workspace + "-name")
                                                .remove("paused")
                                                .remove(repo.workspace)
                                                .apply()
                                            switch("local")
                                        } catch (_: Exception) {
                                            message = R.string.failed
                                        }
                                    }
                                }) {
                                    Text(
                                        stringResource(R.string.logout),
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                    }
                }
                HorizontalDivider()
                Text(
                    stringResource(R.string.appearance),
                    style = MaterialTheme.typography.titleMedium,
                )
                val activity = androidx.activity.compose.LocalActivity.current
                FlowRow {
                    listOf("", "zh-CN", "en").forEach { lang ->
                        FilterChip(
                            prefs.getString("language", "") == lang,
                            {
                                prefs.edit().putString("language", lang).apply()
                                activity?.recreate()
                            },
                            {
                                Text(
                                    when (lang) {
                                        "en" -> "English"
                                        "zh-CN" -> "简体中文"
                                        else -> stringResource(R.string.system_lang)
                                    }
                                )
                            },
                        )
                    }
                }
                ListItem(
                    headlineContent = { Text(stringResource(R.string.dynamic)) },
                    trailingContent = { Switch(dynamic, null) },
                    modifier =
                        Modifier.toggleable(
                            dynamic,
                            role = androidx.compose.ui.semantics.Role.Switch,
                            onValueChange = setDynamic,
                        ),
                )
                HorizontalDivider()
                Text(
                    stringResource(R.string.data_settings),
                    style = MaterialTheme.typography.titleMedium,
                )
                Transfer(repo) { message = it }
                if (!localMode) {
                    val lists by remember(repo) { repo.store.lists() }.collectAsState(emptyList())
                    Text(stringResource(R.string.spaces), style = MaterialTheme.typography.titleMedium)
                    lists.filter { it.version > 0 }.forEach { list ->
                        key(list.id) {
                            Text(if (list.inbox) stringResource(R.string.inbox) else list.title)
                            Members(repo, list.id, close)
                        }
                    }
                }
                val rejected by remember { repo.store.rejected() }.collectAsState(emptyList())
                if (rejected.isNotEmpty()) Text(stringResource(R.string.conflicts))
                rejected.forEach { op ->
                    Text(op.body)
                    TextButton({ scope.launch { repo.store.ack(op.seq) } }) {
                        Text(stringResource(R.string.discard))
                    }
                    TextButton({
                        scope.launch {
                            val v = repo.store.get(op.entityId)?.version ?: 0
                            val data = json.parseToJsonElement(op.body).jsonObject
                            val newBody =
                                JsonObject(
                                    data.filterKeys { it != "mutationId" } +
                                        ("baseVersion" to JsonPrimitive(v))
                                )
                            repo.db.withTransaction {
                                repo.store.ack(op.seq)
                                repo.store.queue(
                                    op.copy(
                                        seq = 0,
                                        mutationId = uid(),
                                        error = null,
                                        body = newBody.toString(),
                                    )
                                )
                            }
                            runCatching { repo.sync() }.onFailure { message = R.string.failed }
                        }
                    }) {
                        Text(stringResource(R.string.apply_local))
                    }
                }

                if (repo.workspace != "local") {
                    OutlinedTextField(
                        invite,
                        { invite = it },
                        label = { Text(stringResource(R.string.token)) },
                    )
                    TextButton({
                        scope.launch {
                            message =
                                try {
                                    repo.remote("accept", buildJsonObject { put("token", invite) })
                                    repo.sync()
                                    R.string.synced
                                } catch (_: Exception) {
                                    R.string.failed
                                }
                        }
                    }) {
                        Text(stringResource(R.string.accept))
                    }
                    TextButton({
                        scope.launch {
                            try {
                                val local = Repo(repo.context)
                                try {
                                    local.init()
                                    local.importLocal(
                                        repo.store.all().filter { it.entityType != "personal" },
                                        repo.workspace,
                                    )
                                } finally {
                                    local.db.close()
                                }
                                pauseAccount()
                            } catch (_: Exception) {
                                message = R.string.failed
                            }
                        }
                    }) {
                        Text(stringResource(R.string.keep_local))
                    }
                    TextButton({
                        pauseAccount()
                    }) {
                        Text(stringResource(R.string.local))
                    }
                }
                HorizontalDivider()
                Text(
                    stringResource(R.string.notifications),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(stringResource(R.string.alerts))
                TextButton({
                    val intent =
                        android.content
                            .Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(
                                android.provider.Settings.EXTRA_APP_PACKAGE,
                                repo.context.packageName,
                            )
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { repo.context.startActivity(intent) }
                        .onFailure { message = R.string.failed }
                }) {
                    Text(stringResource(R.string.notification_permission))
                }
                HorizontalDivider()
                Text(
                    stringResource(R.string.about_nordo) + " · " + BuildConfig.VERSION_NAME,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(close) { Text(stringResource(R.string.close)) } },
    )
    if (signingIn && localMode && paused == null) {
        var url by remember { mutableStateOf(prefs.getString("loginUrl", "https://").orEmpty()) }
        var name by remember { mutableStateOf(prefs.getString("loginName", "").orEmpty()) }
        var password by remember { mutableStateOf("") }
        var status by remember { mutableIntStateOf(0) }
        val busy = status == R.string.syncing
        DisposableEffect(Unit) {
            onDispose {
                prefs.edit().putString("loginUrl", url).putString("loginName", name).apply()
            }
        }
        AlertDialog(
            onDismissRequest = { if (!busy) signingIn = false },
            title = { Text(stringResource(R.string.login)) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        url,
                        {
                            url = it
                            status = 0
                        },
                        Modifier.fillMaxWidth(),
                        enabled = !busy,
                        singleLine = true,
                        keyboardOptions =
                            KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                autoCorrectEnabled = false,
                            ),
                        label = { Text(stringResource(R.string.server)) },
                    )
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                status = R.string.syncing
                                status =
                                    try {
                                        withContext(Dispatchers.IO) {
                                            api(url.trim().trimEnd('/') + "/api/v1/info")
                                        }
                                        R.string.connection_ok
                                    } catch (_: Exception) {
                                        R.string.failed
                                    }
                            }
                        },
                    ) {
                        Text(stringResource(R.string.test_connection))
                    }
                    OutlinedTextField(
                        name,
                        { name = it },
                        Modifier.fillMaxWidth(),
                        enabled = !busy,
                        singleLine = true,
                        keyboardOptions =
                            KeyboardOptions(
                                keyboardType = KeyboardType.Text,
                                autoCorrectEnabled = false,
                            ),
                        label = { Text(stringResource(R.string.username)) },
                    )
                    OutlinedTextField(
                        password,
                        { password = it },
                        Modifier.fillMaxWidth(),
                        enabled = !busy,
                        singleLine = true,
                        keyboardOptions =
                            KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                autoCorrectEnabled = false,
                            ),
                        label = { Text(stringResource(R.string.password)) },
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    if (status != 0)
                        Text(
                            stringResource(status),
                            color =
                                if (status == R.string.failed) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.primary,
                        )
                }
            },
            dismissButton = {
                TextButton({ signingIn = false }, enabled = !busy) {
                    Text(stringResource(R.string.cancel))
                }
            },
            confirmButton = {
                Button(
                    {
                        status = R.string.syncing
                        scope.launch {
                            try {
                                switch(login(repo.context, url, name, password))
                            } catch (_: Exception) {
                                status = R.string.failed
                            }
                        }
                    },
                    enabled =
                        !busy && url.isNotBlank() && name.isNotBlank() && password.isNotEmpty(),
                ) {
                    Text(stringResource(R.string.login))
                }
            },
        )
    }
}

private fun Repo.credentials(): Pair<String, String> {
    val prefs = context.getSharedPreferences("workspaces", 0)
    val data = Base64.decode(prefs.getString(workspace, null), Base64.NO_WRAP)
    return prefs.getString("$workspace-url", null)!! to
        String(cipher(workspace, data.copyOf(12)).doFinal(data.copyOfRange(12, data.size)))
}

private suspend fun Repo.remote(path: String, body: JsonElement? = null): JsonElement =
    withContext(Dispatchers.IO) {
        val (base, key) = credentials()
        api(base + path, key, body)
    }

suspend fun Repo.events() = coroutineScope {
    while (isActive) {
        val (base, key) = runCatching { credentials() }.getOrNull() ?: break
        val ended = CompletableDeferred<Unit>()
        val source =
            EventSources.createFactory(client)
                .newEventSource(
                    Request.Builder()
                        .url(base + "events")
                        .header("Authorization", "Bearer $key")
                        .build(),
                    object : EventSourceListener() {
                        override fun onEvent(
                            eventSource: EventSource,
                            id: String?,
                            type: String?,
                            data: String,
                        ) {
                            launch { runCatching { sync() } }
                        }

                        override fun onClosed(eventSource: EventSource) {
                            ended.complete(Unit)
                        }

                        override fun onFailure(
                            eventSource: EventSource,
                            t: Throwable?,
                            response: Response?,
                        ) {
                            ended.complete(Unit)
                        }
                    },
                )
        try {
            ended.await()
        } finally {
            source.cancel()
        }
        delay(10000)
    }
}

@Composable
fun Members(repo: Repo, list: String, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf("") }
    var members by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var failed by remember { mutableStateOf(false) }
    fun command(path: String, role: String = "", user: String = "") {
        scope.launch {
            try {
                val result =
                    repo
                        .remote(
                            path,
                            buildJsonObject {
                                put("listId", list)
                                put("role", role)
                                put("userId", user)
                            },
                        )
                        .jsonObject
                if (path == "invite") token = result.text("token")
                if (path == "members")
                    members =
                        result.getValue("items").jsonObject.mapValues {
                            it.value.jsonPrimitive.content
                        }
                if (path == "member") {
                    repo.sync()
                    close()
                }
                failed = false
            } catch (_: Exception) {
                failed = true
            }
        }
    }
    TextButton({ command("invite", "viewer") }) {
        Text(stringResource(R.string.invite) + " · " + stringResource(R.string.viewer))
    }
    TextButton({ command("invite", "editor") }) {
        Text(stringResource(R.string.invite) + " · " + stringResource(R.string.editor))
    }
    if (token.isNotBlank()) OutlinedTextField(token, {}, readOnly = true)
    TextButton({ command("members") }) { Text(stringResource(R.string.members)) }
    TextButton({ scope.launch { command("member", "", repo.store.meta("user")!!) } }) {
        Text(stringResource(R.string.leave))
    }
    members.forEach { (id, role) ->
        if (role != "owner") {
            Text(id)
            TextButton({ command("member", if (role == "viewer") "editor" else "viewer", id) }) {
                Text(stringResource(if (role == "viewer") R.string.editor else R.string.viewer))
            }
            TextButton({ command("member", "", id) }) { Text(stringResource(R.string.revoke)) }
        }
    }
    if (failed) Text(stringResource(R.string.failed))
}
