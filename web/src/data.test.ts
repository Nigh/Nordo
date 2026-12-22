import { Temporal } from "@js-temporal/polyfill";
import "fake-indexeddb/auto";
import { test, expect } from "vitest";
import { next, Local } from "./data";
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
