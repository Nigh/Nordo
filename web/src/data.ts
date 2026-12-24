import Dexie, { type Table } from "dexie";
import { Temporal } from "@js-temporal/polyfill";
import { v5 } from "uuid";

export type Rule = {
  frequency: string;
  interval?: number;
  ordinal?: number;
  weekday?: number;
  month?: number;
  monthDay?: number;
  weekdays?: number[];
  lastDayOfMonth?: boolean;
  basis?: string;
  timeZone?: string;
  endDate?: string | null;
};
export type Item = {
  id: string;
  listId: string;
  title: string;
  entityType: "task" | "tag" | "list" | "personal";
  version: number;
  sortKey?: string;
  important?: boolean;
  completed?: boolean;
  completedAt?: string | null;
  deletedAt?: string | null;
  notes?: string;
  dueDate?: string | null;
  dueTime?: string | null;
  timeZone?: string | null;
  recurrence?: Rule | null;
  recurrenceId?: string;
  sequence?: string;
  tagIds?: string[];
  doing?: boolean;
  notToDo?: boolean;
  steps?: {
    tagIds?: string[];
    id: string;
    title: string;
    completed: boolean;
  }[];
  inbox?: boolean;
  group?: string;
  color?: string;
  icon?: string;
  taskId?: string;
  myDayDate?: string | null;
  reminder?: string | null;
};
export type User = {
  ID: string;
  Device: string;
  Name: string;
  Inbox: string;
  Admin: boolean;
};
export type Op = {
  seq?: number;
  mutationId: string;
  deviceId: string;
  entityType: string;
  entityId: string;
  operation: string;
  baseVersion: number;
  patch: Partial<Item>;
  sent?: boolean;
};
function validateCalendar(r: Rule) {
  if (
    r.ordinal &&
    (![-1, 1, 2, 3, 4, 5].includes(r.ordinal) ||
      ![1, 2, 3, 4, 5, 6, 7].includes(r.weekday || 0))
  )
    throw Error("ordinal");
  if (
    (r.monthDay &&
      (!Number.isInteger(r.monthDay) || r.monthDay < 1 || r.monthDay > 31)) ||
    (r.month && (!Number.isInteger(r.month) || r.month < 1 || r.month > 12)) ||
    r.weekdays?.some((w) => !Number.isInteger(w) || w < 1 || w > 7)
  )
    throw Error("calendar");
}
export function next(date: string, rule: Rule, now = Temporal.Now.instant()) {
  validateCalendar(rule);
  let d =
    rule.basis === "completed"
      ? now.toZonedDateTimeISO(rule.timeZone || "UTC").toPlainDate()
      : Temporal.PlainDate.from(date);
  let n = rule.interval || 1;
  if (!Number.isInteger(n) || n < 1 || n > 999) throw Error("interval");
  switch (rule.frequency) {
    case "daily":
      d = d.add({ days: n });
      break;
    case "weekdays":
      while (n) {
        d = d.add({ days: 1 });
        if (d.dayOfWeek < 6) n--;
      }
      break;
    case "weekly":
      if (rule.weekdays?.length) {
        do {
          d = d.add({ days: 1 });
          if (d.dayOfWeek === 1) d = d.add({ weeks: n - 1 });
        } while (!rule.weekdays.includes(d.dayOfWeek));
      } else d = d.add({ weeks: n });
      break;
    case "monthly":
    case "yearly": {
      const day = rule.monthDay || d.day;
      if (rule.frequency === "yearly" && rule.month)
        d = d.with({ month: rule.month, day: 1 });
      d = d.add({ months: n * (rule.frequency === "monthly" ? 1 : 12) });
      if (rule.ordinal) {
        while (d.year <= 9999) {
          const hit = monthHit(d, rule);
          if (hit) {
            d = hit;
            break;
          }
          d = d.add({ months: n * (rule.frequency === "monthly" ? 1 : 12) });
        }
        if (d.year > 9999) throw Error("date");
        break;
      }
      d = d.with({
        day: rule.lastDayOfMonth ? d.daysInMonth : Math.min(day, d.daysInMonth),
      });
      break;
    }
    default:
      throw Error("frequency");
  }
  return rule.endDate && d.toString() > rule.endDate ? null : d.toString();
}
function monthHit(d: Temporal.PlainDate, r: Rule) {
  const start = d.with({ day: 1 }),
    last = d.with({ day: d.daysInMonth });
  if (!r.ordinal)
    return r.lastDayOfMonth ? last : start.with({ day: r.monthDay || d.day });
  const w = r.weekday || 1;
  if (r.ordinal === -1)
    return last.subtract({ days: (last.dayOfWeek - w + 7) % 7 });
  const hit = start.add({
    days: ((w - start.dayOfWeek + 7) % 7) + 7 * (r.ordinal - 1),
  });
  return hit.month === d.month ? hit : null;
}
export function firstDate(date: string, r: Rule) {
  validateCalendar(r);
  let d = Temporal.PlainDate.from(date);
  if (r.frequency === "weekdays" || r.frequency === "weekly") {
    while (
      r.frequency === "weekdays"
        ? d.dayOfWeek > 5
        : r.weekdays?.length && !r.weekdays.includes(d.dayOfWeek)
    )
      d = d.add({ days: 1 });
  } else if (["monthly", "yearly"].includes(r.frequency)) {
    const yearly = r.frequency === "yearly";
    let base = yearly && r.month ? d.with({ month: r.month, day: 1 }) : d;
    while (base.year <= 9999) {
      const hit = monthHit(base, r);
      if (hit && Temporal.PlainDate.compare(hit, d) >= 0) return hit.toString();
      base = base.add({ months: yearly ? 12 : 1 });
    }
    throw Error("date");
  }
  return d.toString();
}
export const today = () => Temporal.Now.plainDateISO().toString();
export function overdue(t: Item) {
  if (!t.dueDate || t.completed) return false;
  if (!t.dueTime) return t.dueDate < today();
  return (
    Temporal.PlainDate.from(t.dueDate).toZonedDateTime({
      timeZone: t.timeZone || "UTC",
      plainTime: t.dueTime,
    }).epochMilliseconds < Date.now()
  );
}
export async function api<T>(
  path: string,
  body?: unknown,
  user?: string,
  method = body ? "POST" : "GET",
): Promise<T> {
  const res = await fetch("/api/v1/" + path, {
    method,
    body: body ? JSON.stringify(body) : undefined,
    headers: {
      "Content-Type": "application/json",
      "X-Nordo": "1",
      "X-Nordo-User": user || "",
    },
    cache: "no-store",
  });
  if (!res.ok) throw Error(String(res.status));
  return res.json();
}
export class Local extends Dexie {
  items!: Table<Item, string>;
  pending!: Table<Op, number>;
  conflicts!: Table<Op, string>;
  meta!: Table<{ key: string; value: string }, string>;
  constructor(public user: User) {
    super("nordo-" + user.ID);
    this.version(1).stores({
      items: "id,listId,entityType,dueDate",
      pending: "++seq,entityId",
      conflicts: "mutationId",
      meta: "key",
    });
  }
  async change(
    id: string,
    patch: Partial<Item>,
    operation = "patch",
    kind: Item["entityType"] = "task",
    baseVersion?: number,
    originalTags?: string[],
  ) {
    await this.transaction("rw", this.items, this.pending, async () => {
      const old = await this.items.get(id);
      if (!old && operation !== "create") throw Error("missing");
      const t = {
        ...old,
        ...patch,
        id,
        entityType: old?.entityType || kind,
        version: old?.version || 0,
      } as Item;
      if (!t.title.trim() || new TextEncoder().encode(t.title).length > 2048)
        throw Error("title");
      if (old?.deletedAt && operation !== "restore" && operation !== "delete")
        throw Error("deleted");
      if (kind === "list") t.listId = id;
      if (t.entityType === "tag" && operation === "delete") {
        await this.items
          .where("listId")
          .equals(t.listId)
          .modify((row: Item) => {
            if (row.entityType !== "task") return;
            for (const owner of [row, ...(row.steps || [])])
              if (owner.tagIds)
                owner.tagIds = owner.tagIds.filter((x) => x !== id);
          });
      }
      if (old && patch.tagIds) {
        const { tagIds, ...rest } = patch;
        const prev = originalTags ?? old.tagIds ?? [];
        const added = tagIds.filter((x) => !prev.includes(x)),
          removed = prev.filter((x) => !tagIds.includes(x));
        t.tagIds = [
          ...new Set([
            ...(old.tagIds || []).filter((x) => !removed.includes(x)),
            ...added,
          ]),
        ];
        patch = {
          ...rest,
          addTags: added,
          removeTags: removed,
        } as Partial<Item>;
      }
      if (old && old.listId !== t.listId && t.entityType === "task") {
        t.tagIds = [];
        t.steps = t.steps?.map((s) => ({ ...s, tagIds: [] }));
      }
      if (t.notToDo && (operation === "complete" || t.completed))
        throw Error("status");
      if (operation === "delete") t.deletedAt = new Date().toISOString();
      if (operation === "restore") t.deletedAt = null;
      if (operation === "complete" || operation === "reopen") {
        t.completed = operation === "complete";
        if (t.completed) {
          const pid = v5(this.user.ID, id);
          if ((await this.items.get(pid))?.doing)
            await this.items.update(pid, { doing: false });
        }
        t.completedAt = t.completed ? new Date().toISOString() : null;
        patch = { completedAt: t.completedAt };
        if (t.completed && t.recurrence && t.dueDate) {
          const dueDate = next(t.dueDate, t.recurrence);
          const recurrenceId = t.recurrenceId || t.id,
            sequence = String(Number(t.sequence || 0) + 1);
          const child = v5(sequence, recurrenceId);
          if (dueDate && !(await this.items.get(child))) {
            const pref = await this.items.get(v5(this.user.ID, id));
            if (pref?.reminder) {
              const zone = t.recurrence.timeZone || "UTC";
              const days = Temporal.PlainDate.from(t.dueDate).until(
                dueDate,
              ).days;
              const local = Temporal.Instant.from(pref.reminder)
                .toZonedDateTimeISO(zone)
                .toPlainDateTime();
              await this.items.add({
                id: v5(this.user.ID, child),
                taskId: child,
                listId: t.listId,
                title: "personal",
                entityType: "personal",
                version: 0,
                reminder: local
                  .add({ days })
                  .toZonedDateTime(zone)
                  .toInstant()
                  .toString(),
              });
            }
            await this.items.add({
              ...t,
              id: child,
              version: 0,
              dueDate,
              recurrenceId,
              sequence,
              completed: false,
              completedAt: null,
              steps: t.steps?.map((s, i) => ({
                ...s,
                id: v5(String(i), child),
                completed: false,
              })),
            });
          }
        }
      }
      await this.items.put(t);
      await this.pending.add({
        entityType: t.entityType,
        entityId: id,
        baseVersion: baseVersion ?? t.version,
        deviceId: this.user.Device,
        operation,
        patch,
        mutationId: crypto.randomUUID(),
      });
    });
  }
  async personal(t: Item, patch: Partial<Item>) {
    const id = v5(this.user.ID, t.id);
    const old = await this.items.get(id);
    await this.change(
      id,
      old
        ? patch
        : { title: "personal", listId: t.listId, taskId: t.id, ...patch },
      old ? "patch" : "create",
      "personal",
    );
  }
  async sync() {
    const send = async () => {
      const user = this.user.ID;
      let cursor = (await this.meta.get("cursor"))?.value;
      if (await this.pending.count()) {
        const session = await api<{
          epoch: string;
          generation: number;
          tagVersion: number;
        }>("sync/state", undefined, user);
        if (session.tagVersion !== 1) throw Error("upgrade");
        if (cursor && cursor.split(".")[0] !== session.epoch) {
          await this.transaction(
            "rw",
            this.pending,
            this.conflicts,
            async () => {
              await this.conflicts.bulkPut(await this.pending.toArray());
              await this.pending.clear();
            },
          );
          cursor = undefined;
        }
      }
      for (const op of await this.pending.toArray()) {
        const queued = await this.pending.get(op.seq!);
        if (!queued) continue;
        const { seq, ...payload } = queued;
        delete payload.sent;
        await this.pending.update(seq!, { sent: true });
        const [r] = await api<
          { entity: Item; error?: string; status?: number; conflicts: object }[]
        >("sync/push", { mutations: [payload] }, user);
        await this.transaction(
          "rw",
          this.items,
          this.pending,
          this.conflicts,
          async () => {
            if (r.error || Object.keys(r.conflicts).length) {
              if (r.status !== 403) await this.conflicts.put(queued);
              if (r.error) cursor = undefined;
            } else {
              await this.pending
                .where("entityId")
                .equals(op.entityId)
                .filter((p) => !p.sent)
                .modify({ baseVersion: r.entity.version });
            }
            await this.pending.delete(seq!);
            if (
              !(await this.pending
                .where("entityId")
                .equals(op.entityId)
                .count()) &&
              r.entity
            )
              await this.items.put(r.entity);
          },
        );
      }
      type Page = { changes: Item[]; cursor: string; more: boolean };
      while (true) {
        let page: Page;
        try {
          page = await api<Page>(
            cursor ? "sync/pull?cursor=" + cursor : "sync/snapshot",
            undefined,
            user,
          );
        } catch (e) {
          if (e instanceof Error && e.message === "410") {
            cursor = undefined;
            continue;
          }
          throw e;
        }
        await this.transaction(
          "rw",
          this.items,
          this.pending,
          this.meta,
          this.conflicts,
          async () => {
            const pending = await this.pending.toArray();
            const ids = new Set(pending.map((p) => p.entityId));
            if (!cursor) {
              const pageIDs = new Set(page.changes.map((t) => t.id));
              const allowed = new Set(
                page.changes
                  .filter((t) => t.entityType === "list")
                  .map((t) => t.id),
              );
              for (const t of await this.items.toArray()) {
                if (!ids.has(t.id) && !pageIDs.has(t.id))
                  await this.items.delete(t.id);
                if (!allowed.has(t.listId) && !ids.has(t.listId)) {
                  await this.pending.where("entityId").equals(t.id).delete();
                  await this.items.delete(t.id);
                  await this.conflicts
                    .filter((op) => op.entityId === t.id)
                    .delete();
                }
              }
              const present = pageIDs;
              for (const p of await this.conflicts.toArray())
                if (
                  !present.has(p.entityId) &&
                  p.operation !== "create" &&
                  p.patch.listId &&
                  !allowed.has(p.patch.listId)
                )
                  await this.conflicts.delete(p.mutationId);
            }
            await this.items.bulkPut(
              page.changes.filter((t) => !ids.has(t.id)),
            );
            await this.meta.put({ key: "cursor", value: page.cursor });
          },
        );
        cursor = page.cursor;
        if (!page.more) break;
      }
    };
    if (navigator.locks) await navigator.locks.request(this.name, send);
    else await send();
  }
}
