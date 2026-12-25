import { Temporal } from "@js-temporal/polyfill";
import "fake-indexeddb/auto";
import { test, expect, vi } from "vitest";
import { next, Local, inMyDay, orderedIds, readOrder, replaceSlots, completedOrder, type Item } from "./data";
import cases from "../../spec/fixtures/recurrence.json";
test.each(cases)("next $date $frequency", (c) =>
  expect(next(c.date, c, Temporal.Instant.fromEpochMilliseconds(0))).toBe(
    c.next,
  ),
);
test("offline writes and duplicate completion", async () => {
  const db = new Local({
    ID: crypto.randomUUID(),
    Name: "demo",
    Admin: false,
    Device: crypto.randomUUID(),
    Inbox: crypto.randomUUID(),
  });
  const id = crypto.randomUUID();
  await db.change(
    id,
    {
      title: "a",
      listId: db.user.Inbox,
      dueDate: "2024-01-31",
      recurrence: { frequency: "monthly" },
    },
    "create",
  );
  await db.change(id, {}, "complete");
  await db.change(id, {}, "complete");
  expect(await db.items.count()).toBe(2);
  expect(await db.pending.count()).toBe(3);
  await expect(db.change(id, { title: "" })).rejects.toThrow();
  expect((await db.items.get(id))?.title).toBe("a");
  await db.delete();
});
import { parseFile, importItems } from "./transfer";
test("CSV import repeats safely and rolls back a failed batch", async () => {
  const db = new Local({
    ID: crypto.randomUUID(),
    Name: "demo",
    Admin: false,
    Device: crypto.randomUUID(),
    Inbox: crypto.randomUUID(),
  });
  const rows = parseFile('title,notes\r\n"one, two","three"', true, db);
  await importItems(db, rows);
  await importItems(db, rows);
  expect(await db.items.count()).toBe(1);
  await expect(
    importItems(db, [
      { ...rows[0], id: crypto.randomUUID() },
      { ...rows[0], id: crypto.randomUUID(), title: "" },
    ]),
  ).rejects.toThrow();
  expect(await db.items.count()).toBe(1);
  await db.delete();
});
import contract from "../../spec/fixtures/contract.json";
test.each(contract.localOrder)("merge saved order $saved", ({ base, saved, expected }) => {
  expect(orderedIds(base, saved)).toEqual(expected);
});
test("local slots survive search, sections and pagination without syncing", async () => {
  const db = new Local({
    ID: crypto.randomUUID(), Name: "demo", Admin: false,
    Device: crypto.randomUUID(), Inbox: crypto.randomUUID(),
  });
  const base = ["a", "b", "c"];
  for (const id of base)
    await db.change(id, { title: id, listId: db.user.Inbox, important: true }, "create");
  const before = await db.items.toArray(), pending = await db.pending.toArray();
  const key = "taskOrder/v1/smart/all_tasks";
  const saved = replaceSlots([], base, ["c", "a", "b"]);
  await db.meta.put({ key, value: JSON.stringify(saved) });
  db.close();
  await db.open();
  const load = async (name: string) => readOrder((await db.meta.get(name))?.value);
  expect(orderedIds(base, await load(key))).toEqual(["c", "a", "b"]);
  expect(orderedIds(base, await load("taskOrder/v1/smart/important"))).toEqual(base);
  expect(await db.items.toArray()).toEqual(before);
  expect(await db.pending.toArray()).toEqual(pending);
  expect(replaceSlots(saved, ["c", "b"], ["b", "c"])).toEqual(["b", "a", "c"]);
  const long = Array.from({ length: 101 }, (_, i) => String(i));
  expect(replaceSlots([], long, [...long.slice(1), "0"])[100]).toBe("0");
  expect(readOrder('["a",1]')).toEqual([]);
  expect(readOrder("{")).toEqual([]);
  await db.delete();
});
test("backfill, title edit and recompletion use only the latest completion instant", async () => {
  const db = new Local({
    ID: crypto.randomUUID(), Name: "demo", Admin: false,
    Device: crypto.randomUUID(), Inbox: crypto.randomUUID(),
  });
  const a = crypto.randomUUID(), b = crypto.randomUUID();
  vi.useFakeTimers({ toFake: ["Date"] });
  try {
    for (const id of [a, b])
      await db.change(id, {
        title: id, listId: db.user.Inbox, dueDate: id === a ? "2025-01-01" : "2026-01-01",
      }, "create");
    vi.setSystemTime(new Date("2026-12-01T00:00Z"));
    await db.change(b, {}, "complete");
    vi.setSystemTime(new Date("2026-12-02T00:00Z"));
    await db.change(a, {}, "complete");
    vi.setSystemTime(new Date("2026-12-03T00:00Z"));
    await db.change(b, { title: "edited" });
    expect((await db.items.toArray()).sort(completedOrder)[0].id).toBe(a);
    await db.change(b, {}, "reopen");
    expect((await db.items.get(b))?.completedAt).toBeNull();
    await db.change(b, {}, "complete");
    expect((await db.items.toArray()).sort(completedOrder)[0].id).toBe(b);
  } finally {
    vi.useRealTimers();
    await db.delete();
  }
});
test("completion sorts by instant, then ID, with missing dates last", () => {
  const rows = [
    { id: "e" }, { id: "d", completedAt: "invalid" },
    { id: "b", completedAt: "2026-01-01T00:00Z" },
    { id: "a", completedAt: "2026-01-01T08:00+08:00" },
    { id: "c", completedAt: "2025-12-31T23:30-01:00" },
  ];
  expect(rows.sort(completedOrder).map((t) => t.id)).toEqual(["c", "a", "b", "d", "e"]);
});
test("scheduled history queues parents once and preserves the chosen completion", async () => {
  const db = new Local({
    ID: crypto.randomUUID(), Name: "demo", Admin: false,
    Device: crypto.randomUUID(), Inbox: crypto.randomUUID(),
  });
  const c = contract.scheduledHistory;
  const now = Temporal.Instant.from("2026-12-23T16:01Z");
  const listId = db.user.Inbox;
  const id = crypto.randomUUID();
  const root: Item = {
    id, listId, entityType: "task", version: 3, title: "Daily",
    dueDate: c.first, recurrence: { frequency: "daily", timeZone: "Asia/Shanghai" },
  };
  await db.items.bulkAdd([{ ...root, id: listId, entityType: "list" }, root]);
  await db.personal(root, { reminder: "2026-12-21T01:00Z", doing: true });
  await db.advance(now);
  expect(await db.advance(now)).toBe(false);
  const before = await db.items.where("entityType").equals("task").sortBy("dueDate");
  expect(before[0]).toEqual(root);
  expect((await db.pending.toArray()).slice(1)).toMatchObject(
    before.slice(0, 3).map((t) => ({
      operation: "advance", entityId: t.id, entityType: "task", patch: {},
    })),
  );
  expect(before[1].dueDate).toBe(c.complete);
  await db.change(before[1].id, {}, "complete");
  const after = await db.items.where("entityType").equals("task").sortBy("dueDate");
  expect(after.filter((t) => !t.completed).map((t) => t.dueDate))
    .toEqual([...c.overdue, c.activeToday]);
  expect(after[1].completedAt).toBeTruthy();
  const pref = await db.items.filter((p) => p.taskId === after[3].id).first();
  expect(pref?.reminder).toBe("2026-12-24T01:00:00Z");
  expect(pref?.doing).toBeFalsy();
  await db.change(after[3].id, {}, "delete");
  expect(await db.advance(now.add({ hours: 48 }))).toBe(false);
  await db.delete();
});
test("an older server cannot consume offline advances", async () => {
  const db = new Local({
    ID: crypto.randomUUID(), Name: "demo", Admin: false,
    Device: crypto.randomUUID(), Inbox: crypto.randomUUID(),
  });
  const listId = db.user.Inbox;
  const root: Item = {
    id: crypto.randomUUID(), listId, entityType: "task", version: 1, title: "Daily",
    dueDate: "2026-12-23", recurrence: { frequency: "daily" },
  };
  await db.items.bulkAdd([{ ...root, id: listId, entityType: "list" }, root]);
  await db.advance(Temporal.Instant.from("2026-12-24T12:00Z"));
  vi.stubGlobal("fetch", async () => Response.json({ tagVersion: 1 }));
  try {
    await expect(db.sync()).rejects.toThrow("upgrade");
    expect(await db.pending.toArray()).toMatchObject([
      { operation: "advance", entityId: root.id, patch: {} },
    ]);
  } finally {
    vi.unstubAllGlobals();
    await db.delete();
  }
});
test("advance respects access, status, rule end and imported occurrences", async () => {
  const db = new Local({
    ID: crypto.randomUUID(), Name: "demo", Admin: false,
    Device: crypto.randomUUID(), Inbox: crypto.randomUUID(),
  });
  const listId = crypto.randomUUID();
  const root: Item = {
    id: crypto.randomUUID(), listId, title: "Repeat", version: 2, entityType: "task",
    dueDate: "2026-12-20", recurrence: { frequency: "daily", endDate: "2026-12-21" },
  };
  await db.items.bulkAdd([
    { ...root, id: listId, entityType: "list" }, root,
    { ...root, id: crypto.randomUUID(), notToDo: true },
    { ...root, id: crypto.randomUUID(), completed: true },
    { ...root, id: crypto.randomUUID(), recurrence: { frequency: "daily", basis: "completed" } },
  ]);
  const now = Temporal.Instant.from("2026-12-24T12:00Z");
  expect(await db.advance(now)).toBe(false);
  for (const role of ["viewer", "editor"]) {
    await db.meta.put({ key: "roles", value: JSON.stringify({ [listId]: role }) });
    expect(await db.advance(now)).toBe(role === "editor");
  }
  expect(await db.pending.count()).toBe(1);
  const imported = { ...root, id: crypto.randomUUID() };
  await db.items.bulkAdd([imported, {
    ...root, id: crypto.randomUUID(), recurrenceId: imported.id, sequence: "1",
    dueDate: null, recurrence: null, deletedAt: now.toString(),
  }]);
  expect(await db.advance(now)).toBe(false);
  await db.change(imported.id, {}, "complete");
  expect(await db.items.count()).toBe(8);
  await db.delete();
});
test("only today's personal reminder puts an active or same-day completed repeat in My Day", () => {
  const day = "2026-12-24";
  const t: Item = {
    id: "a", listId: "b", title: "Daily", entityType: "task", version: 0,
    recurrence: { frequency: "daily" },
  };
  const pref = { ...t, myDayDate: day, doing: true };
  expect(inMyDay(t, pref, day)).toBe(false);
  const reminder = new Date(2026, 11, 24, 0, 1).toISOString();
  const completedToday = new Date(2026, 11, 24, 9, 0).toISOString();
  const completedYesterday = new Date(2026, 11, 23, 23, 59).toISOString();
  expect(inMyDay(t, { ...pref, reminder }, day)).toBe(true);
  expect(inMyDay(t, { ...pref, reminder }, "2026-12-25")).toBe(false);
  expect(inMyDay({ ...t, completed: true }, { ...pref, reminder }, day)).toBe(false);
  expect(inMyDay({ ...t, completed: true, completedAt: completedToday }, { ...pref, reminder }, day)).toBe(true);
  expect(inMyDay({ ...t, completed: true, completedAt: completedYesterday }, { ...pref, reminder }, day)).toBe(false);
  expect(inMyDay({ ...t, notToDo: true }, { ...pref, reminder }, day)).toBe(false);
  expect(inMyDay({ ...t, recurrence: null }, pref, "2026-12-25")).toBe(true);
});
test("shared contract", async () => {
  for (const d of contract.validDates)
    expect(Temporal.PlainDate.from(d).toString()).toBe(d);
  for (const d of contract.invalidDates)
    expect(() => Temporal.PlainDate.from(d)).toThrow();
  for (const v of contract.wallTimes)
    expect(
      Temporal.PlainDateTime.from(v.wall)
        .toZonedDateTime(v.zone)
        .toInstant()
        .toString(),
    ).toBe(v.instant);
  expect([...contract.order].reverse().sort()).toEqual(contract.order);
  const db = new Local({
    ID: crypto.randomUUID(),
    Name: "demo",
    Admin: false,
    Device: crypto.randomUUID(),
    Inbox: crypto.randomUUID(),
  });
  const id = crypto.randomUUID();
  for (const op of contract.operations) {
    if (op.conflict || op.error) continue;
    await db.change(
      id,
      op.operation === "create"
        ? { ...op.patch, listId: db.user.Inbox }
        : op.patch,
      op.operation,
    );
  }
  const item = await db.items.get(id);
  expect(item?.title).toBe("Edited");
  expect(item?.notes).toBe("Independent");
  expect(item?.deletedAt).toBeTruthy();
  await db.delete();
});
