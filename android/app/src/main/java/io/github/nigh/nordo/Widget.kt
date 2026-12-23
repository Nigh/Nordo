package io.github.nigh.nordo

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.glance.*
import androidx.glance.action.*
import androidx.glance.appwidget.*
import androidx.glance.appwidget.action.*
import androidx.glance.layout.*
import androidx.glance.text.*
import androidx.glance.unit.ColorProvider
import java.time.LocalDate

class WidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = TasksWidget()
}

private val workspaceKey = ActionParameters.Key<String>("workspace")
private val taskKey = ActionParameters.Key<String>("task")

class CompleteItem : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val workspace = parameters[workspaceKey] ?: return
        if (workspace != Alarm.active(context)) return
        val r = Repo(context, workspace)
        try {
            val t = r.store.get(parameters[taskKey] ?: return) ?: return
            if (t.deletedAt == null && !t.completed) r.write(t, "complete")
        } finally {
            r.db.close()
        }
    }
}

class ChooseList : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val ws = Alarm.active(context)
        val repo = Repo(context, ws)
        val ids =
            try {
                listOf("") + repo.store.all().filter { it.entityType == "list" }.map { it.id }
            } finally {
                repo.db.close()
            }
        val prefs = context.getSharedPreferences("widgets", 0)
        val k = ws + glanceId.toString()
        prefs.edit().putString(k, ids[(ids.indexOf(prefs.getString(k, "")) + 1) % ids.size]).apply()
        refreshWidgets(context)
    }
}

private var refreshKey by mutableStateOf(Any())

suspend fun refreshWidgets(context: Context) {
    // Glance can reuse an active composition without calling provideGlance again.
    refreshKey = Any()
    TasksWidget().updateAll(context)
}

class TasksWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            val revision = refreshKey
            val ws = Alarm.active(context)
            val items by
                key(revision) {
                    produceState<List<Item>>(emptyList()) {
                        val repo = Repo(context, ws)
                        try {
                            value = repo.store.all()
                        } finally {
                            repo.db.close()
                        }
                    }
                }
            val current =
                context.getSharedPreferences("widgets", 0).getString(ws + id.toString(), "")
            val list = items.find { it.id == current && it.entityType == "list" }
            val title = list?.title ?: context.getString(R.string.day)
            val visible = items.filter {
                it.entityType == "task" &&
                    !it.completed &&
                    (if (list == null) it.myDayDate == LocalDate.now().toString()
                    else it.listId == list.id)
            }

            val style = TextStyle(color = ColorProvider(Color(0xff244982)))
            Column(GlanceModifier.fillMaxSize().background(Color(0xffedf3ff)).padding(12.dp)) {
                Row(GlanceModifier.fillMaxWidth()) {
                    Text(
                        title,
                        GlanceModifier.defaultWeight()
                            .clickable(actionRunCallback<ChooseList>())
                            .padding(8.dp),
                        style,
                    )
                    Text(
                        "＋",
                        GlanceModifier.clickable(
                                actionStartActivity(
                                    Intent(context, MainActivity::class.java)
                                        .setAction("io.github.nigh.nordo.ADD")
                                        .putExtra("list", list?.id)
                                )
                            )
                            .padding(8.dp),
                        style,
                    )
                }
                visible.take(6).forEach { t ->
                    Text(
                        "○   " +
                            t.title +
                            (if (t.important) "  ★" else "") +
                            (t.dueDate?.let { "  ·  $it" } ?: ""),
                        GlanceModifier.fillMaxWidth()
                            .clickable(
                                actionRunCallback<CompleteItem>(
                                    actionParametersOf(workspaceKey to ws, taskKey to t.id)
                                )
                            )
                            .padding(8.dp),
                        style,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
