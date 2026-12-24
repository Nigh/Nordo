import Papa from "papaparse";
import { v5, validate } from "uuid";
import { type Item, Local, next } from "./data";
export function parseFile(data: string, csv: boolean, db: Local): Item[] {
  let items: Item[];
  if (csv) {
    const parsed = Papa.parse<Record<string, string>>(data, {
      header: true,
      skipEmptyLines: true,
    });
    if (parsed.errors.length) throw Error("CSV");
    items = parsed.data.map((row, i) => ({
      entityType: "task",
      id: row.id || v5(JSON.stringify(row) + i, db.user.ID),
      title: row.title,
      notes: row.notes || "",
      listId: db.user.Inbox,
      version: 0,
      completed: row.completed === "true",
      important: row.important === "true",
      dueDate: row.dueDate || null,
    }));
  } else {
    const file = JSON.parse(data);
    if (
      file.format !== "nordo" ||
      file.version !== 1 ||
      !Array.isArray(file.items)
    )
      throw Error("JSON");
    items = file.items;
  }
  const ids = new Set<string>();
  for (const t of items) {
    if (
      !validate(t.id) ||
      ids.has(t.id) ||
      !t.title?.trim() ||
      !["task", "tag", "list", "personal"].includes(t.entityType)
    )
      throw Error("item");
    ids.add(t.id);
    if (
      t.dueDate &&
      new Date(t.dueDate).toISOString().slice(0, 10) !== t.dueDate
    )
      throw Error("date");
    if (t.recurrence) next(t.dueDate!, t.recurrence);
  }
  return items.filter((t) => !t.deletedAt);
}
export async function importItems(db: Local, items: Item[]) {
  const map = new Map(
    items.map((t) => [
      t.id,
      t.inbox ? db.user.Inbox : v5("import/" + t.id, db.user.ID),
    ]),
  );
  await db.transaction("rw", db.items, db.pending, async () => {
    for (const type of ["list", "tag", "task", "personal"]) {
      for (const t of items.filter((i) => i.entityType === type)) {
        if (t.inbox || (await db.items.get(t.id))) continue;
        const id = map.get(t.id)!;
        if (await db.items.get(id)) continue;
        if (type === "personal") {
          const task = await db.items.get(map.get(t.taskId!)!);
          if (!task) throw Error("task");
          await db.personal(task, {
            doing: !!t.doing,
            myDayDate: t.myDayDate || null,
            reminder: t.reminder || null,
          });
          continue;
        }
        if (type === "list" || type === "tag") {
          await db.change(
            id,
            {
              listId: type === "tag" ? map.get(t.listId) || db.user.Inbox : id,
              title: t.title,
              sortKey: t.sortKey,
              color: t.color,
              icon: t.icon,
              group: t.group,
            },
            "create",
            type,
          );
          continue;
        }
        const listId = map.get(t.listId) || db.user.Inbox;
        await db.change(
          id,
          {
            listId,
            title: t.title,
            notes: t.notes || "",
            notToDo: t.notToDo,
            tagIds: t.tagIds?.map((x) => map.get(x)!),
            steps:
              t.steps?.map((s) => ({
                ...s,
                tagIds: s.tagIds?.map((x) => map.get(x)!),
              })) || [],
            important: !!t.important,
            dueDate: t.dueDate || null,
            dueTime: t.dueTime || null,
            timeZone: t.timeZone || null,
            sortKey: t.sortKey || Date.now().toString(),
            recurrence: t.completed ? null : t.recurrence || null,
          },
          "create",
        );
        if (
          (t.doing || t.myDayDate || t.reminder) &&
          !items.some((p) => p.entityType === "personal" && p.taskId === t.id)
        ) {
          await db.personal(
            { ...t, id, listId },
            {
              doing: !!t.doing,
              myDayDate: t.myDayDate || null,
              reminder: t.reminder || null,
            },
          );
        }
        if (t.completed) {
          await db.change(id, {}, "complete");
          if (t.recurrence) await db.change(id, { recurrence: t.recurrence });
        }
      }
    }
  });
}
