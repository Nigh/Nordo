package io.github.nigh.nordo

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import java.time.Instant
import kotlinx.coroutines.*

class Alarm : BroadcastReceiver() {
    companion object {
        fun active(c: Context) =
            c.getSharedPreferences("workspaces", 0).getString("active", "local")!!

        private fun action(c: Context, ws: String, id: String, op: String): PendingIntent {
            val intent =
                Intent(c, Alarm::class.java).setAction(op).setData(Uri.parse("nordo://$ws/$id"))
            return PendingIntent.getBroadcast(
                c,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        suspend fun schedule(c: Context, r: Repo) {
            if (active(c) != r.workspace) return
            val a = c.getSystemService(AlarmManager::class.java)
            val pending = action(c, r.workspace, "next", "ring")
            a.cancel(pending)
            val next = r.store.alarm() ?: return
            val at = Instant.parse(next.reminder).toEpochMilli()
            if (Build.VERSION.SDK_INT < 31 || a.canScheduleExactAlarms()) {
                try {
                    a.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
                    return
                } catch (_: SecurityException) {}
            }
            a.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        }
    }

    override fun onReceive(c: Context, i: Intent) {
        val ws = active(c)
        if (i.data != null && i.data?.host != ws) return
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            val repo = Repo(c, ws)
            try {
                val manager = c.getSystemService(NotificationManager::class.java)
                val id = i.data?.lastPathSegment
                if (id != null && id != "next") {
                    val item = repo.store.get(id) ?: return@launch
                    if (!item.notToDo && !item.completed && item.deletedAt == null)
                        when (i.action) {
                            "done" -> repo.write(item, "complete")
                            "snooze" ->
                                repo.write(
                                    item.copy(reminder = Instant.now().plusSeconds(600).toString())
                                )
                        }
                    manager.cancel(id, 1)
                }
                manager.createNotificationChannel(
                    NotificationChannel(
                        "tasks",
                        c.localized().getString(R.string.reminder),
                        NotificationManager.IMPORTANCE_HIGH,
                    )
                )
                while (true) {
                    val item = repo.store.alarm() ?: break
                    if (Instant.parse(item.reminder) > Instant.now()) break
                    val open =
                        PendingIntent.getActivity(
                            c,
                            0,
                            Intent(c, MainActivity::class.java)
                                .setData(Uri.parse("nordo://$ws/${item.id}")),
                            PendingIntent.FLAG_IMMUTABLE,
                        )
                    if (
                        Build.VERSION.SDK_INT < 33 ||
                            c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                                PackageManager.PERMISSION_GRANTED
                    ) {
                        manager.notify(
                            item.id,
                            1,
                            Notification.Builder(c, "tasks")
                                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                                .setContentTitle(item.title)
                                .setContentIntent(open)
                                .setOnlyAlertOnce(true)
                                .setAutoCancel(true)
                                .addAction(
                                    Notification.Action.Builder(
                                            null,
                                            c.localized().getString(R.string.done),
                                            action(c, ws, item.id, "done"),
                                        )
                                        .build()
                                )
                                .addAction(
                                    Notification.Action.Builder(
                                            null,
                                            c.localized().getString(R.string.snooze),
                                            action(c, ws, item.id, "snooze"),
                                        )
                                        .build()
                                )
                                .build(),
                        )
                    }
                    repo.store.set(Meta("shown/" + item.id, requireNotNull(item.reminder)))
                }
                schedule(c, repo)
            } finally {
                repo.db.close()
                result.finish()
            }
        }
    }
}
