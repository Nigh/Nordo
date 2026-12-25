<script lang="ts">
  import ActionDialog, { ask } from "./ActionDialog.svelte";
  import { onMount, tick } from "svelte";
  import { cubicOut } from "svelte/easing";
  import { SvelteMap } from "svelte/reactivity";
  import { liveQuery } from "dexie";
  import { registerSW } from "virtual:pwa-register";
  import { Temporal } from "@js-temporal/polyfill";
  import {
    Ban,
    Sun,
    Moon,
    Languages,
    Star,
    CalendarDays,
    List,
    CheckCircle,
    Clock,
    Plus,
    Menu,
    X,
    Settings,
    Search,
    Lightbulb,
    RefreshCw,
    Trash2,
    Copy,
    ChevronRight,
    GripVertical,
  } from "@lucide/svelte";
  import {
    firstDate,
    completedOrder,
    completionInstant,
    orderedIds,
    readOrder,
    replaceSlots,
    next,
    Local,
    api,
    today,
    inMyDay,
    overdue,
    type User,
    type Item,
    type Op,
  } from "./data";
  import strings from "./strings.json";
  import { parseFile, importItems } from "./transfer";
  import Webhooks from "./Webhooks.svelte";
  import Access from "./Access.svelte";
  import Papa from "papaparse";
  type Key = keyof typeof strings;
  const nav = [
    ["day", Sun],
    ["important", Star],
    ["planned", CalendarDays],
    ["all_tasks", List],
    ["completed", CheckCircle],
    ["not_todo", Ban],
    ["overdue", Clock],
    ["suggestions", Lightbulb],
  ] as const;
  let language = $state(localStorage.lang || "");
  let zh = $derived((language || navigator.language).startsWith("zh"));
  let dark = $state(
    localStorage.mode
      ? localStorage.mode === "dark"
      : matchMedia("(prefers-color-scheme:dark)").matches,
  );
  function tr(k: Key) {
    return strings[k][zh ? 1 : 0];
  }
  $effect(() => {
    localStorage.lang = language;
    document.documentElement.lang = zh ? "zh-CN" : "en";
    document.documentElement.dataset.theme = dark ? "xianii" : "xianii-light";
    localStorage.mode = dark ? "dark" : "light";
  });
  let db = $state.raw<Local>(),
    user = $state.raw<User>(),
    items = $state.raw<Item[]>([]),
    roles = $state.raw<Record<string, string>>({}),
    conflicts = $state.raw<Op[]>([]);
  let view = $state<string>("day"),
    query = $state(""),
    draft = $state(""),
    step = $state(""),
    menu = $state(false),
    prefs = $state(false);
  let original: Item | undefined;
  let edit = $state<Item>(),
    day = $state(today()),
    undo = $state<string[]>([]);
  let mode = $state<"login" | "register" | "setup">("login"),
    name = $state(""),
    password = $state(""),
    token = $state("");
  let status = $state<Key>("offline"),
    error = $state(""),
    ready = $state(false),
    update = $state(false);
  let search = $state<HTMLInputElement>(),
    timer: number,
    events: EventSource | undefined;
  let alertTask = $state<Item>();
  let install = $state<{ prompt: () => Promise<void> }>();
  let unsubscribe = () => {},
    busy = false,
    again = false,
    retry = 0,
    failures = 0;
  const channel = new BroadcastChannel("nordo-account");
  const updateApp = registerSW({
    onNeedRefresh() {
      update = true;
    },
  });
  let limit = $state(100),
    pending = $state(0),
    lastSync = $state("");
  $effect(() => {
    if (view || query) {
      limit = 100;
      collapsed = [];
    }
  });
  const lists = $derived(
    items
      .filter((i) => i.entityType === "list" && !i.deletedAt)
      .sort(
        (a, b) => (a.group || "").localeCompare(b.group || "") || order(a, b),
      ),
  );
  const listIds = $derived(new Set(lists.map((l) => l.id)));
  const tasks = $derived(
    items.filter(
      (i) => i.entityType === "task" && !i.deletedAt && listIds.has(i.listId),
    ),
  );
  const personal = $derived(
    new Map(
      items
        .filter((i) => i.entityType === "personal")
        .map((i) => [i.taskId, i]),
    ),
  );
  const tags = $derived(
    items
      .filter(
        (t) => t.entityType === "tag" && !t.deletedAt && listIds.has(t.listId),
      )
      .sort(
        (a, b) => (a.group || "").localeCompare(b.group || "") || order(a, b),
      ),
  );
  const selected = $derived(tags.find((i) => i.id === view));
  const selectedTag = $derived(query.trim() ? undefined : selected);
  let collapsed = $state<Key[]>([]);
  let animateAt = 0;
  let reducedMotion = matchMedia("(prefers-reduced-motion: reduce)").matches;
  $effect(() => {
    void [view, query, db];
    animateAt = performance.now() + 80;
  });
  function taskMotion(node: HTMLElement, { enter }: { enter: boolean }) {
    if (reducedMotion || performance.now() < animateAt) return { duration: 0 };
    const height = node.getBoundingClientRect().height;
    return {
      duration: enter ? 260 : 220,
      easing: cubicOut,
      css: (t: number) => {
        const y = enter ? (1 - t) * -10 : 0;
        const x = enter ? 0 : (1 - t) * 18;
        const s = 0.97 + 0.03 * t;
        return `opacity:${t};min-height:0;max-height:${height * t}px;padding-top:${5 * t}px;padding-bottom:${5 * t}px;transform:translate3d(${x}px,${y}px,0) scale(${s});overflow:hidden;border-bottom-color:color-mix(in srgb,currentColor ${Math.round(12 * t)}%,transparent);`;
      },
    };
  }
  function taskEnter(node: HTMLElement) {
    return taskMotion(node, { enter: true });
  }
  function taskExit(node: HTMLElement) {
    return taskMotion(node, { enter: false });
  }
  const orderKey = $derived("taskOrder/v1/" + (query.trim() ? "search"
    : selectedTag ? "tag/" + view : "smart/" + view));
  let saved = $state.raw<string[]>();
  $effect(() => {
    const local = db, key = orderKey;
    saved = undefined;
    if (!local || key === "taskOrder/v1/smart/completed") return;
    const sub = liveQuery(() => local.meta.get(key)).subscribe({
      next: (row) => (saved = readOrder(row?.value)),
      error: show,
    });
    return () => sub.unsubscribe();
  });
  const filtered = $derived.by(() => {
    const q = query.trim().toLowerCase();
    return tasks
      .filter((t) => {
        if (q)
          return [t.title, t.notes, ...(t.steps || []).map((s) => s.title)]
            .join(" ")
            .toLowerCase()
            .includes(q);
        if (t.notToDo) return view === "not_todo";
        if (view === "not_todo") return false;
        if (view === "untagged") return !t.tagIds?.length;
        if (selectedTag)
          return (
            t.tagIds?.includes(view) ||
            t.steps?.some((s) => s.tagIds?.includes(view))
          );
        const mine = personal.get(t.id)?.myDayDate;
        switch (view) {
          case "day":
            return inMyDay(t, personal.get(t.id), day);
          case "important":
            return t.important && !t.completed;
          case "planned":
            return !t.completed;
          case "all_tasks":
            return true;
          case "completed":
            return t.completed;
          case "overdue":
            return overdue(t, day);
          case "suggestions":
            return (
              !t.completed &&
              !personal.get(t.id)?.doing &&
              mine !== day &&
              (mine ===
                Temporal.PlainDate.from(day).subtract({ days: 1 }).toString() ||
                (t.dueDate &&
                  t.dueDate >= day &&
                  t.dueDate <=
                    Temporal.PlainDate.from(day).add({ days: 7 }).toString()))
            );
          default:
            return false;
        }
      })
      .sort(
        (a, b) =>
          Number(!!a.completed) - Number(!!b.completed) ||
          (a.completed ? completedOrder(a, b) : 0) ||
          (!q && view === "planned"
            ? Number(overdue(b)) - Number(overdue(a)) ||
              (a.dueDate || "9999-99-99").localeCompare(
                b.dueDate || "9999-99-99",
                "en",
                { ignorePunctuation: false },
              ) ||
              (a.dueTime || "").localeCompare(b.dueTime || "")
            : !q && view === "day"
              ? Number(!!personal.get(b.id)?.doing && !b.completed) -
                Number(!!personal.get(a.id)?.doing && !a.completed)
              : 0) ||
          order(a, b),
      );
  });
  const history = $derived.by(() => {
    const series = new SvelteMap<string, Item[]>();
    if (!query.trim() && (view === "completed" || view === "overdue")) {
      for (const t of filtered) {
        if (!t.recurrence && !t.recurrenceId) continue;
        const id = t.recurrenceId || t.id;
        const entries = series.get(id);
        if (entries) entries.push(t);
        else series.set(id, [t]);
      }
      if (view === "overdue")
        for (const entries of series.values())
          entries.sort((a, b) => (b.dueDate || "").localeCompare(a.dueDate || ""));
    }
    return series;
  });
  const baseRows = $derived(history.size
    ? filtered.filter((t) => {
        const entries = history.get(t.recurrenceId || t.id);
        return !entries || entries[0] === t;
      })
    : filtered);
  const groups = $derived(baseRows.map(section));
  const layout = $derived.by(() => {
    const rows = baseRows.slice();
    const segments = new SvelteMap<string, string[]>();
    const rank = saved?.length
      ? new SvelteMap(orderedIds(rows.map((t) => t.id), saved).map((id, i) => [id, i] as const))
      : undefined;
    function movable(t: Item) {
      return !t.completed && !history.has(t.recurrenceId || t.id)
        && (!selectedTag || t.tagIds?.includes(view));
    }
    for (let start = 0; start < rows.length;) {
      let end = start + 1;
      if (movable(rows[start]))
        while (end < rows.length && groups[start] === groups[end] && movable(rows[end])) end++;
      if (end > start + 1 && saved) {
        const part = rows.slice(start, end);
        if (rank) part.sort((a, b) => rank.get(a.id)! - rank.get(b.id)!);
        const ids = part.map((t) => t.id);
        part.forEach((t, i) => {
          rows[start + i] = t;
          segments.set(t.id, ids);
        });
      }
      start = end;
    }
    return { rows, segments };
  });
  const rows = $derived(layout.rows);
  function order(a: Item, b: Item) {
    return (
      (a.sortKey || "").localeCompare(b.sortKey || "") ||
      a.id.localeCompare(b.id)
    );
  }
  function section(t: Item): Key | undefined {
    if (query.trim()) return;
    if (view === "day")
      return personal.get(t.id)?.doing && !t.completed
        ? "doing"
        : "today_label";
    if (view !== "planned") return;
    if (!t.dueDate) return "unscheduled";
    if (overdue(t)) return "overdue";
    const days = Temporal.PlainDate.from(day).until(t.dueDate).days;
    return days === 0
      ? "today_label"
      : days === 1
        ? "tomorrow"
        : days <= 7
          ? "week_ahead"
          : "later";
  }
  let tagQuery = $state(""),
    tagTarget = $state(""),
    doing = $state(false),
    offset = $state(0),
    clock = $state(""),
    start = $state("");
  const owner = $derived(
    tagTarget ? edit?.steps?.find((x) => x.id === tagTarget) : edit,
  );
  function toggleTag(id: string) {
    if (owner)
      owner.tagIds = owner.tagIds?.includes(id)
        ? owner.tagIds.filter((x) => x !== id)
        : [...(owner.tagIds || []), id];
  }
  async function createTag() {
    if (!edit || !tagQuery.trim()) return;
    const id = crypto.randomUUID();
    const match = tags.find(
      (x) =>
        x.listId === edit?.listId &&
        x.title.toLowerCase() === tagQuery.trim().toLowerCase(),
    );
    if (!match)
      await db!.change(
        id,
        {
          title: tagQuery.trim(),
          listId: edit.listId,
          sortKey: String(Date.now()),
        },
        "create",
        "tag",
      );
    if (!owner?.tagIds?.includes(match?.id || id)) toggleTag(match?.id || id);
    tagQuery = "";
    void sync();
  }
  const rule = $derived(edit?.recurrence);
  function dates(t: Item, anchor: string): string[] {
    if (!t.recurrence || !anchor) return [];
    const r = t.recurrence;
    try {
      if (
        r.endDate &&
        Temporal.PlainDate.from(r.endDate).toString() !== r.endDate
      )
        return [];
      let d: string | null = firstDate(anchor, r);
      if (
        !original?.recurrence &&
        d === day &&
        t.dueTime &&
        Temporal.Now.plainTimeISO().toString().slice(0, 5) > t.dueTime
      )
        d = next(d, { ...r, basis: "scheduled" });
      const out: string[] = [];
      while (d && out.length < 3 && (!r.endDate || d <= r.endDate)) {
        out.push(d);
        d = next(d, { ...r, basis: "scheduled" });
      }
      return out;
    } catch {
      return [];
    }
  }
  function label(l: Item) {
    return l.inbox ? tr("inbox") : l.title;
  }
  function show(e: unknown) {
    error =
      e instanceof Error && e.message === "upgrade"
        ? tr("upgrade")
        : tr("failed") +
          (e instanceof Error && /^\d+$/.test(e.message)
            ? " · " + e.message
            : "");
  }
  async function sync() {
    if (!db) return;
    if (busy) {
      again = true;
      return;
    }
    clearTimeout(retry);
    busy = true;
    status = "syncing";
    try {
      await db.sync();
      failures = 0;
      lastSync = new Date().toLocaleString(zh ? "zh-CN" : "en");
      status = "synced";
    } catch (e) {
      status = "offline";
      if (e instanceof Error && e.message === "upgrade") show(e);
      if (
        e instanceof TypeError ||
        (e instanceof Error && /^(429|5..)$/.test(e.message))
      ) {
        const delay = Math.min(30000, 500 * 2 ** Math.min(failures++, 6));
        retry = window.setTimeout(sync, delay + (Math.random() * delay) / 4);
      }
      if (e instanceof Error && e.message === "401") {
        alertTask = undefined;
        events?.close();
        unsubscribe();
        delete localStorage.account;
        ready = true;
        db.close();
        db = undefined;
        user = undefined;
        items = [];
        edit = undefined;
        conflicts = [];
        prefs = false;
        view = "day";
        draft = query = "";
      }
    } finally {
      busy = false;
      if (again) {
        again = false;
        void sync();
      }
    }
  }
  async function open(u: User) {
    user = u;
    localStorage.account = JSON.stringify(u);
    db = new Local(u);
    const local = db;
    void navigator.storage?.persist?.().catch(() => false);
    const sub = liveQuery(() =>
      Promise.all([
        local.items.toArray(),
        local.conflicts.toArray(),
        local.pending.count(),
        local.meta.get("roles"),
      ]),
    ).subscribe(([a, b, n, access]) => {
      roles = JSON.parse(access?.value || "{}");
      items = a;
      if (!(view in strings) && !a.some((t) => t.id === view && !t.deletedAt)) {
        view = "untagged";
        edit = undefined;
      }
      conflicts = b;
      pending = n;
    });
    unsubscribe = () => sub.unsubscribe();
    events = new EventSource("/api/v1/events");
    events.onmessage = sync;
    await sync();
    ready = true;
  }
  async function auth() {
    try {
      if (localStorage.revoke) {
        location.reload();
        return;
      }
      await api(mode === "setup" ? "setup" : "auth/" + mode, {
        username: name,
        password,
        token,
        deviceId:
          localStorage.device || (localStorage.device = crypto.randomUUID()),
      });
      password = "";
      token = "";
      error = "";
      channel.postMessage("switch");
      await open(await api<User>("auth/me"));
    } catch (e) {
      show(e);
    }
  }
  async function logout() {
    if (!db) return;
    if ((await db.pending.count()) || (await db.conflicts.count())) {
      download("json");
      if (!(await ask(tr("confirm") + " · " + tr("logout")))) return;
    }
    try {
      await api("auth/logout", {}, user?.ID);
    } catch (e) {
      if (!(e instanceof TypeError) || !(await ask(tr("offline_logout"))))
        return;
      localStorage.revoke = user?.ID;
    }
    delete localStorage.account;
    events?.close();
    unsubscribe();
    channel.postMessage("switch");
    await db.delete();
    location.reload();
  }
  onMount(() => {
    channel.onmessage = () => {
      db?.close();
      location.reload();
    };
    void (async () => {
      try {
        if (localStorage.revoke) {
          try {
            await api("auth/logout", {}, localStorage.revoke);
            delete localStorage.revoke;
          } catch (e) {
            if (e instanceof Error && e.message === "401")
              delete localStorage.revoke;
            else throw e;
          }
        }
        const info = await api<{ setup: boolean; api: number }>("info");
        if (info.api !== 1) {
          error = tr("invalid_version");
          return;
        }
        if (info.setup) {
          delete localStorage.account;
          mode = "setup";
        } else await open(await api<User>("auth/me"));
      } catch (e) {
        if (e instanceof Error && e.message === "401")
          delete localStorage.account;
        if (e instanceof TypeError && localStorage.account)
          await open(JSON.parse(localStorage.account));
      }
      ready = true;
    })();
    const interval = setInterval(() => {
      day = today();
      void sync();
    }, 30000);
    const reminders = setInterval(async () => {
      const local = db;
      if (!local || alertTask) return;
      for (const pref of personal.values()) {
        if (!pref.reminder || Date.parse(pref.reminder) > Date.now()) continue;
        const task = tasks.find(
          (t) => t.id === pref.taskId && !t.completed && !t.notToDo,
        );
        if (!task) continue;
        const key = "shown/" + task.id;
        if ((await local.meta.get(key))?.value === pref.reminder) continue;
        if (local !== db) break;
        await local.meta.put({ key, value: pref.reminder });
        alertTask = task;
        break;
      }
    }, 15000);
    return () => {
      clearTimeout(retry);
      clearInterval(reminders);
      clearInterval(interval);
      events?.close();
      unsubscribe();
      channel.close();
    };
  });
  async function change(
    id: string,
    p: Partial<Item>,
    op = "patch",
    kind: Item["entityType"] = "task",
  ) {
    try {
      await db!.change(id, p, op, kind);
      void sync();
    } catch (e) {
      show(e);
    }
  }
  async function add() {
    if (!draft.trim() || !user || !db) return;
    try {
      const id = crypto.randomUUID();
      const local = db,
        owner = user,
        active = view;
      const title = draft.trim();
      const listId = selectedTag?.listId || owner.Inbox;
      await local.transaction("rw", local.items, local.pending, async () => {
        await local.change(
          id,
          {
            title,
            listId,
            sortKey: Date.now().toString(),
            important: active === "important",
            tagIds: selectedTag ? [selectedTag.id] : [],
          },
          "create",
        );
        if (active === "day")
          await local.personal({ id, listId } as Item, { myDayDate: day });
      });
      if (
        !["planned", "untagged", "day"].includes(active) &&
        !selected &&
        active !== "important"
      )
        view = "all_tasks";
      draft = "";
      query = "";
      void sync();
    } catch (e) {
      show(e);
    }
  }
  async function remove(ids: string[]) {
    if (
      ids.some((id) => tags.some((t) => t.id === id)) &&
      !(await ask(
        tr("tag_delete") +
          " (" +
          tasks.filter(
            (t) =>
              t.tagIds?.includes(ids[0]) ||
              t.steps?.some((x) => x.tagIds?.includes(ids[0])),
          ).length +
          ")",
      ))
    )
      return;
    const undoable = ids.filter((id) => !tags.some((t) => t.id === id));
    if (ids.includes(view)) view = "untagged";
    for (const id of ids) await change(id, {}, "delete");
    edit = undefined;
    undo = undoable;
    clearTimeout(timer);
    timer = window.setTimeout(() => (undo = []), 8000);
  }
  function restore() {
    for (const id of undo) void change(id, {}, "restore");
    undo = [];
  }
  function begin(t: Item) {
    original = items.find((i) => i.id === t.id);
    edit = structuredClone(t);
    tagQuery = tagTarget = "";
    doing = !!personal.get(t.id)?.doing && !t.completed;
    start = t.dueDate || day;
    clock = "";
    offset = 0;
    const at = personal.get(t.id)?.reminder;
    if (at && t.dueDate) {
      const dt = Temporal.Instant.from(at).toZonedDateTimeISO(
        t.recurrence?.timeZone || Temporal.Now.timeZoneId(),
      );
      clock = dt.toPlainTime().toString().slice(0, 5);
      offset = dt.toPlainDate().until(t.dueDate).days;
    }
    step = "";
    prefs = false;
  }
  async function save() {
    if (!edit?.title.trim() || edit.steps?.some((s) => !s.title.trim())) {
      error = tr("invalid");
      return;
    }
    const t = $state.snapshot(edit);
    const old = original;
    if (t.entityType === "task") {
      if (t.recurrence) {
        if (
          clock &&
          (!Number.isInteger(offset) || offset < 0 || offset > 9999)
        ) {
          error = tr("invalid");
          return;
        }
        const first = dates(t, start)[0];
        if (
          !first ||
          (t.recurrence.interval || 1) > 999 ||
          (t.recurrence.interval ?? 1) < 1
        ) {
          error = tr("invalid");
          return;
        }
        t.dueDate = first;
      }
      if (!t.dueDate) {
        t.dueDate = null;
        t.dueTime = null;
        if (t.recurrence) {
          error = tr("invalid");
          return;
        }
      }
      if (!t.dueTime) t.dueTime = null;
      if (t.recurrence) {
        t.recurrence.interval ||= 1;
        t.recurrence.endDate ||= null;
      }
      if (t.dueTime && !t.timeZone) t.timeZone = Temporal.Now.timeZoneId();
    }
    if (t.entityType === "tag") {
      t.title = t.title.trim();
      if (
        tags.some(
          (x) =>
            x.id !== t.id &&
            x.listId === t.listId &&
            x.title.toLowerCase() === t.title.toLowerCase(),
        )
      ) {
        error = tr("invalid");
        return;
      }
    }
    const expired =
      old?.notToDo &&
      !t.notToDo &&
      Date.parse(personal.get(t.id)?.reminder || "") < Date.now();
    if (expired && !(await ask(tr("past_reminder")))) return;
    const patch = Object.fromEntries(
      Object.entries(t).filter(
        ([k, v]) =>
          !["entityType", "version", "id"].includes(k) &&
          JSON.stringify(old?.[k as keyof Item]) !== JSON.stringify(v),
      ),
    );
    try {
      if (Object.keys(patch).length)
        await db!.change(
          t.id,
          patch,
          old ? "patch" : "create",
          t.entityType,
          old?.version || undefined,
          old?.tagIds || [],
        );
      if (t.entityType === "task") {
        const pref = personal.get(t.id);
        const reminder = expired
          ? null
          : t.recurrence && t.dueDate
            ? clock
              ? Temporal.PlainDate.from(t.dueDate)
                  .subtract({ days: offset || 0 })
                  .toZonedDateTime({
                    timeZone:
                      t.recurrence.timeZone || Temporal.Now.timeZoneId(),
                    plainTime: clock,
                  })
                  .toInstant()
                  .toString()
              : null
            : pref?.reminder;
        if (!!pref?.doing !== doing || reminder !== pref?.reminder)
          await db!.personal(t, { doing: doing && !t.notToDo, reminder });
      }
      edit = undefined;
      void sync();
    } catch (e) {
      show(e);
    }
  }
  function toggle(t: Item) {
    void change(t.id, {}, t.completed ? "reopen" : "complete");
  }
  function writable(t: Item) {
    return t.listId === user?.Inbox || ["owner", "editor"].includes(roles[t.listId]);
  }
  const tagSegments = $derived.by(() => {
    const segments = new SvelteMap<string, string[]>();
    let ids: string[] = [];
    for (const [i, tag] of tags.entries()) {
      if (!writable(tag)) {
        ids = [];
        continue;
      }
      if ((tags[i - 1]?.group || "") !== (tag.group || "")) ids = [];
      ids.push(tag.id);
      segments.set(tag.id, ids);
    }
    return segments;
  });
  const stepIds = $derived(edit && writable(edit) ? edit.steps?.map((s) => s.id) : undefined);

  type Source = {
    kind: "task" | "step" | "tag";
    ids: string[];
    id: string;
    title: string;
    button: HTMLButtonElement;
  };
  let picked = $state.raw<Source>();
  let destination = $state(-1);
  let dragOffsetY = $state(0);
  let dragHeight = $state(0);
  let pointer: {
    source: Source;
    id: number;
    x: number;
    y: number;
    startY: number;
    startScroll: number;
    scroller: HTMLElement | null;
    active: boolean;
  } | undefined;
  let frame = 0;

  function rowShift(kind: Source["kind"], ids: string[] | undefined, id: string) {
    if (!picked || !ids || picked.kind !== kind || picked.ids !== ids) return 0;
    const from = ids.indexOf(picked.id);
    const index = ids.indexOf(id);
    if (from < 0 || index < 0 || destination < 0 || index === from) return 0;
    const h = dragHeight || 58;
    if (from < destination && index > from && index <= destination) return -h;
    if (from > destination && index >= destination && index < from) return h;
    return 0;
  }
  function dragProps(kind: Source["kind"], ids: string[] | undefined, id: string) {
    const inSeg = !!picked && !!ids && picked.kind === kind && picked.ids === ids;
    const held = inSeg && picked!.id === id;
    const shift = inSeg && !held ? rowShift(kind, ids, id) : 0;
    return {
      dragging: held && !!pointer?.active,
      shifting: inSeg && !held,
      style: held && pointer?.active
        ? `transform:translate3d(0,${dragOffsetY}px,0) scale(1.018);`
        : shift
          ? `transform:translate3d(0,${shift}px,0);`
          : undefined,
    };
  }

  $effect.pre(() => {
    void [layout, tagSegments, stepIds];
    const focus = document.activeElement;
    if (focus instanceof HTMLButtonElement && focus.classList.contains("grip")) {
      void tick().then(() => {
        if (document.activeElement === document.body && focus.isConnected)
          focus.focus({ preventScroll: true });
      });
    }
  });

  function cancelMove() {
    cancelAnimationFrame(frame);
    const p = pointer;
    pointer = undefined;
    if (p?.source.button.hasPointerCapture(p.id)) p.source.button.releasePointerCapture(p.id);
    picked = undefined;
    destination = -1;
    dragOffsetY = 0;
    dragHeight = 0;
  }
  $effect(() => {
    // Invalidate the captured segment when navigating or receiving new data.
    void [layout, tagSegments, stepIds, menu, prefs, collapsed, limit, edit, db];
    return cancelMove;
  });

  async function saveTags(local: Local, ids: string[], from: number, index: number) {
    const start = tags.findIndex((t) => t.id === ids[0]);
    const group = tags.slice(start, start + ids.length);
    const [moved] = group.splice(from, 1);
    group.splice(index, 0, moved);
    const before = tags[start - 1], after = tags[start + ids.length];
    const name = group[0].group || "";
    const lower = (before?.group || "") === name ? before : undefined;
    const upper = (after?.group || "") === name ? after : undefined;
    const prev = group[index - 1] || lower, next = group[index + 1] || upper;
    const a = prev ? Number(prev.sortKey) : 0;
    const b = next ? Number(next.sortKey) : a + 20000;
    const midpoint = Math.floor((a + b) / 2);
    const single = Number.isSafeInteger(midpoint) && a >= 0 && midpoint > a && midpoint < b
      && midpoint < 1e13 && (!prev || prev.sortKey?.length === 13) && (!next || next.sortKey?.length === 13);
    const low = lower ? Number(lower.sortKey) : 0;
    const high = upper ? Number(upper.sortKey) : 1e13;
    const stride = Math.min(10000, Math.floor((high - low) / (ids.length + 1)));
    if (!single && !(stride > 0)) throw Error("sortKey");
    await local.transaction("rw", local.items, local.pending, async () => {
      for (const [i, tag] of group.entries()) {
        if (single && i !== index) continue;
        const sortKey = String(single ? midpoint : low + (i + 1) * stride).padStart(13, "0");
        if (sortKey !== tag.sortKey) await local.change(tag.id, { sortKey }, "patch", "tag");
      }
    });
    void sync();
  }

  async function drop() {
    const source = picked, to = destination, local = db;
    cancelMove();
    if (!source || !local || to < 0) return;
    const { kind, ids, id, button } = source;
    const from = ids.indexOf(id);
    button.focus({ preventScroll: true });
    if (from === to) return;
    try {
      if (kind === "step") {
        const steps = edit!.steps!;
        const [step] = steps.splice(from, 1);
        steps.splice(to, 0, step);
        return;
      }
      if (kind === "tag") {
        await saveTags(local, ids, from, to);
        return;
      }
      const moved = ids.slice();
      moved.splice(from, 1);
      moved.splice(to, 0, id);
      const value = JSON.stringify(replaceSlots(saved!, ids, moved));
      await local.meta.put({ key: orderKey, value });
    } catch (e) {
      show(e);
    }
  }
  function activate(source: Source) {
    if (!picked) {
      picked = source;
      destination = source.ids.indexOf(source.id);
    } else if (picked.ids === source.ids && picked.id !== source.id) {
      destination = source.ids.indexOf(source.id);
      void drop();
    } else cancelMove();
  }
  function startPointer(e: PointerEvent, source: Source) {
    if (!e.isPrimary || e.button !== 0 || pointer) return;
    source.button.setPointerCapture(e.pointerId);
    const row = source.button.closest<HTMLElement>("[data-row]");
    const scroller = row?.closest<HTMLElement>(".scroll, aside") ?? null;
    pointer = {
      source,
      id: e.pointerId,
      x: e.clientX,
      y: e.clientY,
      startY: e.clientY,
      startScroll: scroller?.scrollTop ?? 0,
      scroller,
      active: false,
    };
  }
  function locate(x: number, y: number) {
    cancelAnimationFrame(frame);
    destination = -1;
    if (!picked) return;
    const row = document.elementFromPoint(x, y)?.closest<HTMLElement>("[data-row]");
    const target = row?.dataset.row;
    if (!row || !target || row.dataset.kind !== picked.kind) return;
    const index = picked.ids.indexOf(target);
    if (index < 0) return;
    const rect = row.getBoundingClientRect();
    const slot = index + Number(y >= rect.top + rect.height / 2);
    destination = slot - Number(slot > picked.ids.indexOf(picked.id));
    const scroller = row.closest<HTMLElement>(".scroll, aside")!;
    const { top, bottom } = scroller.getBoundingClientRect();
    const delta = y < top + 48 && index > 0 ? -8
      : y > bottom - 48 && index < picked.ids.length - 1 ? 8 : 0;
    if (delta) frame = requestAnimationFrame(() => {
      const previous = scroller.scrollTop;
      scroller.scrollBy(0, delta);
      if (scroller.scrollTop !== previous) {
        if (pointer?.active)
          dragOffsetY = (y - pointer.startY) + (scroller.scrollTop - pointer.startScroll);
        locate(x, y);
      }
    });
  }
  function movePointer(e: PointerEvent) {
    if (!pointer || pointer.id !== e.pointerId) return;
    if (!pointer.active) {
      if (Math.hypot(e.clientX - pointer.x, e.clientY - pointer.y) < 6) return;
      pointer.active = true;
      const row = pointer.source.button.closest<HTMLElement>("[data-row]");
      dragHeight = row?.getBoundingClientRect().height || 58;
      pointer.startY = e.clientY;
      pointer.startScroll = pointer.scroller?.scrollTop ?? 0;
      picked = pointer.source;
    }
    dragOffsetY = (e.clientY - pointer.startY) + ((pointer.scroller?.scrollTop ?? 0) - pointer.startScroll);
    locate(e.clientX, e.clientY);
  }
  function endPointer(e: PointerEvent) {
    if (!pointer || pointer.id !== e.pointerId) return;
    if (pointer.active) {
      locate(e.clientX, e.clientY);
      void drop();
    } else {
      const source = pointer.source;
      pointer = undefined;
      activate(source);
    }
  }
  function gripKey(e: KeyboardEvent) {
    if (!picked || pointer || e.currentTarget !== picked.button) return;
    if (e.key === "Enter" || e.key === " ") {
      e.preventDefault();
      e.stopPropagation();
      void drop();
    } else if (e.key === "ArrowUp" || e.key === "ArrowDown") {
      e.preventDefault();
      const to = destination + (e.key === "ArrowUp" ? -1 : 1);
      if (to < 0 || to >= picked.ids.length) return;
      const row = picked.button.closest(".scroll, aside")!
        .querySelector(`[data-kind="${picked.kind}"][data-row="${CSS.escape(picked.ids[to])}"]`);
      if (row) {
        destination = to;
        row.scrollIntoView({ block: "nearest" });
      }
    }
  }
  function key(e: KeyboardEvent) {
    if (document.querySelector("dialog[open]")) return;
    if (e.key === "Escape") {
      if (picked || pointer) {
        cancelMove();
        return;
      }
      prefs = menu = false;
      edit = undefined;
      query = "";
    }
    if (e.isComposing || !(e.metaKey || e.ctrlKey)) return;
    if (e.key === "k") {
      e.preventDefault();
      menu = true;
      setTimeout(() => search?.focus(), 0);
    }
    if (e.key === "Enter" && edit?.entityType === "task" && !edit.notToDo)
      toggle(edit);
    if (
      e.key === "z" &&
      !(
        e.target instanceof HTMLInputElement ||
        e.target instanceof HTMLTextAreaElement
      )
    )
      restore();
  }
  function download(format: string) {
    const data =
      format === "json"
        ? JSON.stringify({
            format: "nordo",
            version: 1,
            items: items.filter((t) => !t.deletedAt && listIds.has(t.listId)),
          })
        : Papa.unparse(
            tasks.map((t) => ({
              id: t.id,
              title: t.title,
              notes: t.notes,
              dueDate: t.dueDate,
              completed: t.completed,
              important: t.important,
              listId: t.listId,
            })),
            { escapeFormulae: true },
          );
    const link = document.createElement("a");
    link.href = URL.createObjectURL(new Blob([data]));
    link.download = "nordo." + format;
    link.click();
    URL.revokeObjectURL(link.href);
  }
  async function transfer(file?: File) {
    if (!file || !db) return;
    try {
      const rows = parseFile(
        await file.text(),
        file.name.toLowerCase().endsWith(".csv"),
        db,
      );
      if (
        !(await ask(
          (file.name.toLowerCase().endsWith(".csv")
            ? tr("transfer_loss") + "\n"
            : "") +
            tr("preview") +
            " · " +
            rows.length +
            " · " +
            tr("skip") +
            "\n" +
            rows
              .slice(0, 5)
              .map((t) => t.title)
              .join("\n"),
        ))
      )
        return;
      await importItems(db, rows);
      view = "all_tasks";
      prefs = false;
      void sync();
    } catch (e) {
      show(e);
    }
  }
  async function share(id: string) {
    const role = await ask(tr("share"), "role");
    if (!role) return;
    try {
      const res = await api<{ token: string }>(
        "invite",
        { listId: id, role },
        user?.ID,
      );
      await ask(tr("token"), "result", res.token);
    } catch (e) {
      show(e);
    }
  }
</script>

{#snippet grip(kind: Source["kind"], item: { id: string; title: string }, ids?: string[])}
  {#if ids && ids.length > 1}
    {const active = $derived(picked?.ids === ids && picked.id === item.id)}
    {const target = $derived(picked?.ids === ids && ids[destination] === item.id && !active)}
    <button
      type="button"
      class={["grip", {
        held: active,
        before: target && destination < ids.indexOf(picked!.id),
        after: target && destination > ids.indexOf(picked!.id),
      }]}
      aria-label={tr("reorder") + " " + item.title}
      onpointerdown={(e) => startPointer(e, { kind, ids, id: item.id, title: item.title, button: e.currentTarget })}
      onpointermove={movePointer}
      onpointerup={endPointer}
      onpointercancel={cancelMove}
      onlostpointercapture={(e) => { if (pointer?.id === e.pointerId) cancelMove(); }}
      onclick={(e) => {
        if (!e.detail) activate({ kind, ids, id: item.id, title: item.title, button: e.currentTarget });
      }}
      onkeydown={gripKey}
    ><GripVertical size={18} /></button>
  {/if}
{/snippet}
<div class="sr-only" aria-live="polite">
  {#if picked}{tr("moving")} · {picked.title} · {destination + 1} / {picked.ids.length}{/if}
</div>
<ActionDialog {tr} />
<svelte:window
  onblur={cancelMove}
  onkeydown={key}
  ononline={sync}
  onoffline={() => (status = "offline")}
  onbeforeinstallprompt={(e) => {
    e.preventDefault();
    install = e as unknown as typeof install;
  }}
/>
{#if error}<button class="toastmsg" onclick={() => (error = "")}>
    {error} ×
  </button>{/if}
{#if !user}
  <main class="auth">
    <form
      novalidate
      onsubmit={(e) => {
        e.preventDefault();
        if (!name.trim() || password.length < 10) {
          error = zh
            ? "请输入用户名和至少 10 位密码"
            : "Enter a username and a password of at least 10 characters";
          return;
        }
        void auth();
      }}
    >
      <img src="/nordo.svg" width="52" alt="" />
      <h1>Nordo</h1>
      <p>To do, or not to do.</p>
      {#if ready}
        <label>
          {tr("username")}<input
            class="input"
            required
            placeholder={tr("username")}
            bind:value={name}
            autocomplete="username"
          />
        </label>
        <label>
          {tr("password")}<input
            class="input"
            type="password"
            minlength="10"
            required
            placeholder={tr("password")}
            bind:value={password}
            autocomplete={mode === "login"
              ? "current-password"
              : "new-password"}
          />
        </label>
        {#if mode !== "login"}<label>
            {tr("token")}<input
              class="input"
              placeholder={tr("token")}
              bind:value={token}
            />
          </label>{/if}
        <button class="btn btn-primary">{tr(mode)}</button>
        {#if mode !== "setup"}<button
            type="button"
            onclick={() => (mode = mode === "login" ? "register" : "login")}
          >
            {tr(mode === "login" ? "register" : "login")}
          </button>{/if}
      {/if}
      <button type="button" onclick={() => (zh = !zh)}>
        {zh ? "English" : "简体中文"}
      </button>
    </form>
  </main>
{:else}
  <div class="shell">
    <nav class={{ shown: menu }}>
      <div class="brand">
        <img src="/nordo.svg" alt="" width="30" />Nordo<button
          class="mobile"
          onclick={() => (menu = false)}
          aria-label={tr("close")}
        >
          <X />
        </button>
      </div>
      <label class="find">
        <Search size={17} /><input
          placeholder={tr("search")}
          bind:this={search}
          bind:value={query}
          onkeydown={(e) => {
            if (e.key === "Enter") menu = false;
          }}
        />
      </label>
      <div class="scroll">
        {#each nav as [id, Icon] (id)}
          <button
            class={{ active: !query && view === id }}
            onclick={() => {
              query = "";
              menu = false;
              view = id;
              edit = undefined;
            }}
          >
            <Icon size={18} />{tr(id)}
          </button>
        {/each}
        <hr />
        <h3>{tr("tags")}</h3>
        <button
          class={{ active: view === "untagged" }}
          onclick={() => {
            view = "untagged";
            menu = false;
            query = "";
            edit = undefined;
          }}
        >
          # {tr("untagged")}
        </button>
        {#each tags as tag, i (tag.id)}
          {#if tag.group && tags[i - 1]?.group !== tag.group}<h3>
              {tag.group}
            </h3>{/if}
          {const tagDrag = $derived(dragProps("tag", tagSegments.get(tag.id), tag.id))}
          <div
            class={["tag-row", { "dragging-row": tagDrag.dragging, "shifting-row": tagDrag.shifting }]}
            style={tagDrag.style}
            data-kind="tag"
            data-row={tag.id}
          >
            {@render grip("tag", tag, tagSegments.get(tag.id))}
          <button
            class={{ active: view === tag.id }}
            onclick={() => {
              view = tag.id;
              menu = false;
              query = "";
              edit = undefined;
            }}
          >
            <span style:color={tag.color || "inherit"}>
              {tag.icon || "#"}
            </span>{tag.title}
          </button>
          </div>
        {/each}
        <button
          onclick={() => {
            begin({
              id: crypto.randomUUID(),
              entityType: "tag",
              title: "",
              listId: user!.Inbox,
              version: 0,
              sortKey: String(Date.now()),
            });
            menu = false;
          }}
        >
          <Plus size={18} />{tr("new_tag")}
        </button>
      </div>
      <button
        onclick={() => {
          prefs = true;
          menu = false;
          edit = undefined;
        }}
      >
        <Settings size={18} />{user.Name}
      </button>
    </nav>
    <main class="workspace">
      <header>
        <button
          class="mobile"
          onclick={() => (menu = true)}
          aria-label={tr("menu")}
        >
          <Menu />
        </button>
        <h1>
          {query
            ? tr("search")
            : selected
              ? selected.title
              : tr(view in strings ? (view as Key) : "untagged")}
        </h1>
        {#if selected}<button
            onclick={() => begin(selected!)}
            aria-label={tr("settings")}
          >
            •••
          </button>{/if}
        <button class="sync" onclick={sync}>
          <RefreshCw size={14} />{tr(status)}
        </button>
      </header>
      <p>
        {new Intl.DateTimeFormat(zh ? "zh-CN" : "en", {
          weekday: "long",
          month: "long",
          day: "numeric",
        }).format(new Date(day + "T12:00"))}
      </p>
      <div class="scroll">
        {#each rows.slice(0, limit) as t, i (history.size && t.recurrenceId || t.id)}
          {const entries = $derived(history.get(t.recurrenceId || t.id))}
          {#if groups[i] && groups[i - 1] !== groups[i]}
            <button
              class="section"
              aria-expanded={!collapsed.includes(groups[i]!)}
              onclick={() => {
                const key = groups[i]!;
                collapsed = collapsed.includes(key)
                  ? collapsed.filter((x) => x !== key)
                  : [...collapsed, key];
              }}
            >
              {collapsed.includes(groups[i]!) ? "▸" : "▾"}
              {tr(groups[i]!)} · {groups.filter((x) => x === groups[i]).length}
            </button>{/if}
          {#if entries}
            <details class="history">
              <summary>
                <span>{t.title} · {tr("history")}</span>
                <span>({entries.length})</span>
                <ChevronRight size={20} aria-hidden="true" />
              </summary>
              {#each entries as occurrence (occurrence.id)}
                {const date = $derived(occurrence.dueDate || tr("unscheduled"))}
                {const completed = $derived(completionInstant(occurrence))}
                <div class="child">
                  <label>
                    <input
                      type="checkbox"
                      class="completion"
                      disabled={!writable(occurrence)}
                      checked={!!occurrence.completed}
                      onchange={() => toggle(occurrence)}
                      aria-label={tr("done") + " " + occurrence.title + " " + date}
                    />
                  </label>
                  <button class="name" onclick={() => begin(occurrence)}>
                    <span class="sr-only">{occurrence.title}</span>
                    <span>{tr("scheduled_for")} · {date}</span>
                    {#if completed}
                      <small>{tr("completed_on")} · {completed
                        .toZonedDateTimeISO(Temporal.Now.timeZoneId()).toPlainDate().toString()}</small>
                    {/if}
                  </button>
                </div>
              {/each}
            </details>
          {:else if !groups[i] || !collapsed.includes(groups[i]!)}
            {const rowDrag = $derived(dragProps("task", layout.segments.get(t.id), t.id))}
            <div
              class={[
                "task",
                {
                  undated: groups[i] === "unscheduled",
                  done: t.completed,
                  active: t.id === edit?.id,
                  "dragging-row": rowDrag.dragging,
                  "shifting-row": rowDrag.shifting,
                },
              ]}
              style={rowDrag.style}
              in:taskEnter
              out:taskExit
              role="group"
              data-kind="task"
              data-row={t.id}
            >
              {#if !selectedTag || t.tagIds?.includes(view)}
                {@render grip("task", t, layout.segments.get(t.id))}
                <input
                  type="checkbox"
                  class="completion"
                  disabled={t.notToDo}
                  checked={!!t.completed}
                  onchange={() => toggle(t)}
                  aria-label={tr("done") + " " + t.title}
                />
                <button class="name" onclick={() => begin(t)}>
                  {#if !selectedTag || t.tagIds?.includes(view)}<span>
                      {t.title}
                    </span>{/if}
                  <small class="chips">
                    {#if t.notToDo}{tr(
                        "not_todo",
                      )}{:else if personal.get(t.id)?.doing && !t.completed}{tr(
                        "doing",
                      )}{/if}
                    {#each tags
                      .filter((x) => t.tagIds?.includes(x.id))
                      .slice(0, 2) as tag (tag.id)}<b>#{tag.title}</b>{/each}
                    {#if (t.tagIds?.length || 0) > 2}+{t.tagIds!.length -
                        2}{/if}
                  </small>
                  {#if t.dueDate || t.steps?.length || t.recurrence}<small
                      class={{ late: overdue(t) }}
                    >
                      {t.dueDate || ""}
                      {t.dueTime || ""}
                      {t.recurrence ? "↻" : ""}
                      {t.steps?.length
                        ? t.steps.filter((s) => s.completed).length +
                          "/" +
                          t.steps.length
                        : ""}
                    </small>{/if}
                </button>
                <button
                  onclick={() => change(t.id, { important: !t.important })}
                  aria-label={tr("important")}
                >
                  <Star
                    size={19}
                    fill={t.important ? "currentColor" : "none"}
                  />
                </button>
              {/if}
            </div>
            {#if selectedTag}
              {#each t.steps?.filter( (s) => s.tagIds?.includes(view) ) || [] as child (child.id)}
                <div class="child">
                  <input
                    class="completion"
                    type="checkbox"
                    aria-label={tr("done") + " " + child.title}
                    checked={child.completed}
                    onchange={() =>
                      change(t.id, {
                        steps: t.steps?.map((s) =>
                          s.id === child.id
                            ? { ...s, completed: !s.completed }
                            : s,
                        ),
                      })}
                  />
                  <button
                    class="name"
                    onclick={() => {
                      begin(t);
                      tagTarget = child.id;
                    }}
                  >
                    ↳ {child.title} <small>· {t.title}</small>
                  </button>
                </div>
              {/each}
            {/if}
          {/if}
        {:else}<div class="empty">
            <CheckCircle size={36} />{tr("empty")}
          </div>{/each}
        {#if rows.length > limit}<button onclick={() => (limit += 100)}>
            {tr("more")}
          </button>{/if}
      </div>
      <form
        class="quick"
        onsubmit={(e) => {
          e.preventDefault();
          void add();
        }}
      >
        <Plus size={20} /><input
          bind:value={draft}
          placeholder={tr("add")}
        /><button disabled={!draft.trim()} aria-label={tr("add")}>
          <ChevronRight />
        </button>
      </form>
    </main>
    {#if edit || prefs}
      <aside class={{ preferences: !edit }}>
        <button
          class="close"
          onclick={() => {
            edit = undefined;
            prefs = false;
          }}
          aria-label={tr("close")}
        >
          <X size={20} />
        </button>
        {#if edit}
          <input
            class="title"
            placeholder={tr("add")}
            bind:value={edit.title}
          />
          {#if edit.entityType === "task"}
            {#if !edit.completed}<div class="chips">
                {#each ["todo", "doing", "not_todo"] as status (status)}
                  <button
                    aria-pressed={status ===
                      (edit.notToDo ? "not_todo" : doing ? "doing" : "todo")}
                    onclick={() => {
                      doing = status === "doing";
                      edit!.notToDo = status === "not_todo";
                    }}
                  >
                    {tr(status as Key)}
                  </button>
                {/each}
              </div>{/if}
            {#if !edit.recurrence}<button
              class="action"
              onclick={async () => {
                if (edit) {
                  await db!.personal(edit, {
                    myDayDate:
                      personal.get(edit.id)?.myDayDate === day ? null : day,
                  });
                  void sync();
                }
              }}
            >
              <Sun size={18} />{tr("day")}
              {personal.get(edit.id)?.myDayDate === day ? "✓" : ""}
            </button>{/if}
            <strong>
              {tr("tags")} · {tagTarget
                ? owner === edit
                  ? ""
                  : edit.steps?.find((x) => x.id === tagTarget)?.title
                : edit.title}
            </strong>
            <div class="chips">
              {#if tagTarget}<button onclick={() => (tagTarget = "")}>
                  ↩ {edit.title}
                </button>{/if}
              {#each tags.filter((x) => x.listId === edit?.listId && x.title
                    .toLowerCase()
                    .includes(tagQuery.trim().toLowerCase())) as tag (tag.id)}
                <button
                  aria-pressed={!!owner?.tagIds?.includes(tag.id)}
                  onclick={() => toggleTag(tag.id)}
                >
                  #{tag.title}
                </button>{/each}
            </div>
            <form
              onsubmit={(e) => {
                e.preventDefault();
                void createTag().catch(show);
              }}
            >
              <input
                aria-label={tr("tag_search")}
                placeholder={tr("tag_search")}
                bind:value={tagQuery}
              /><button disabled={!tagQuery.trim()} aria-label={tr("new_tag")}>
                <Plus size={18} />
              </button>
            </form>
            <strong>{tr("steps")}</strong>
            {#each edit.steps || [] as s (s.id)}
              {const stepDrag = $derived(dragProps("step", stepIds, s.id))}
              <div
                class={["step", { "dragging-row": stepDrag.dragging, "shifting-row": stepDrag.shifting }]}
                style={stepDrag.style}
                data-kind="step"
                data-row={s.id}
              >
                {@render grip("step", s, stepIds)}
                <input
                  type="checkbox"
                  aria-label={tr("done") + " " + s.title}
                  bind:checked={s.completed}
                /><input class="input" bind:value={s.title} /><button
                  aria-label={tr("tags") + " " + s.title}
                  aria-pressed={tagTarget === s.id}
                  onclick={() => {
                    tagTarget = tagTarget === s.id ? "" : s.id;
                    tagQuery = "";
                  }}
                >
                  # {s.tagIds?.length || 0}
                </button><button
                  aria-label={tr("delete_task") + " " + s.title}
                  onclick={() => {
                    if (tagTarget === s.id) tagTarget = "";
                    edit!.steps = edit!.steps?.filter(
                      (step) => step.id !== s.id,
                    );
                  }}
                >
                  ×
                </button>
              </div>{/each}
            <form
              onsubmit={(e) => {
                e.preventDefault();
                if (edit && step.trim()) {
                  edit.steps = [
                    ...(edit.steps || []),
                    { id: crypto.randomUUID(), title: step, completed: false },
                  ];
                  step = "";
                }
              }}
            >
              <input
                class="input"
                bind:value={step}
                placeholder={"＋ " + tr("steps")}
              />
            </form>
            <label>
              {#if edit.recurrence}<details>
                  <summary>{tr("start_date")} · {start}</summary><input
                    type="date"
                    bind:value={start}
                  />
                </details>{:else}{tr("due")}<input
                  type="date"
                  bind:value={edit.dueDate}
                />{/if}
            </label>
            <label>
              {tr("time")}<input type="time" bind:value={edit.dueTime} />
            </label>
            <label>
              {tr("reminder")}{#if edit.recurrence}<input
                  type="time"
                  bind:value={clock}
                />{:else}<input
                  type="datetime-local"
                  value={personal.get(edit.id)?.reminder
                    ? Temporal.Instant.from(personal.get(edit.id)!.reminder!)
                        .toZonedDateTimeISO(Temporal.Now.timeZoneId())
                        .toPlainDateTime()
                        .toString()
                        .slice(0, 16)
                    : ""}
                  onchange={async (e) => {
                    await db!.personal(edit!, {
                      reminder: e.currentTarget.value
                        ? new Date(e.currentTarget.value).toISOString()
                        : null,
                    });
                    void sync();
                  }}
                />
              {/if}
            </label>
            {#if edit.recurrence && clock}<label>
                {tr("days_before")}<input
                  type="number"
                  min="0"
                  bind:value={offset}
                />
              </label>{/if}
            <small>{tr("active_only")}</small>
            <label>
              {tr("repeat")}<select
                value={edit.recurrence?.frequency || "none"}
                onchange={(e) => {
                  const frequency = e.currentTarget.value;
                  edit!.recurrence =
                    frequency === "none"
                      ? null
                      : {
                          frequency,
                          interval: 1,
                          monthDay: Number((edit!.dueDate || day).slice(-2)),
                          timeZone: Temporal.Now.timeZoneId(),
                        };
                  start = edit!.dueDate || day;
                  if (frequency !== "none") edit!.dueDate ||= day;
                }}
              >
                {#each ["none", "daily", "weekdays", "weekly", "monthly", "yearly"] as f (f)}<option
                    value={f}
                  >
                    {tr(f as Key)}
                  </option>{/each}
              </select>
            </label>
            {#if edit.recurrence && rule}
              <input
                class="input"
                aria-label={tr("interval")}
                placeholder={tr("interval")}
                type="number"
                min="1"
                max="999"
                bind:value={edit.recurrence.interval}
              />

              {#if rule.frequency === "yearly"}<label>
                  {tr("month_label")}<select
                    value={rule.month || Number(start.slice(5, 7))}
                    onchange={(e) =>
                      (rule.month = Number(e.currentTarget.value))}
                  >
                    {#each Array.from({ length: 12 }, (_, i) => i + 1) as m (m)}<option
                        value={m}
                      >
                        {m}
                      </option>{/each}
                  </select>
                </label>{/if}
              {#if ["monthly", "yearly"].includes(rule.frequency)}
                <label>
                  {tr("repeat")}<select
                    value={rule.ordinal
                      ? "ordinal"
                      : rule.lastDayOfMonth
                        ? "last_day"
                        : "month_day"}
                    onchange={(e) => {
                      rule.ordinal =
                        e.currentTarget.value === "ordinal" ? 1 : 0;
                      rule.weekday = 1;
                      rule.lastDayOfMonth =
                        e.currentTarget.value === "last_day";
                    }}
                  >
                    {#each ["month_day", "last_day", "ordinal"] as key (key)}<option
                        value={key}
                      >
                        {tr(key as Key)}
                      </option>{/each}
                  </select>
                </label>
                {#if rule.ordinal}<div class="chips">
                    <select
                      aria-label={tr("ordinal")}
                      bind:value={rule.ordinal}
                    >
                      {#each [1, 2, 3, 4, 5, -1] as n (n)}<option value={n}>
                          {n === -1 ? tr("last_week") : n}
                        </option>{/each}
                    </select>
                    <select aria-label={tr("weekly")} bind:value={rule.weekday}>
                      {#each [1, 2, 3, 4, 5, 6, 7] as n (n)}<option value={n}>
                          {new Intl.DateTimeFormat(zh ? "zh-CN" : "en", {
                            weekday: "long",
                          }).format(new Date(2024, 0, n))}
                        </option>{/each}
                    </select>
                  </div>
                {:else if !rule.lastDayOfMonth}<label>
                    {tr("month_day")}<input
                      type="number"
                      min="1"
                      max="31"
                      bind:value={rule.monthDay}
                    />
                  </label>{/if}
              {/if}
              <label>
                {tr("end_date")}
                {#if rule.frequency === "monthly"}<input
                    type="month"
                    value={rule.endDate?.slice(0, 7) || ""}
                    onchange={(e) => {
                      const m = e.currentTarget.value;
                      rule.endDate = m
                        ? Temporal.PlainYearMonth.from(m)
                            .toPlainDate({
                              day: Temporal.PlainYearMonth.from(m).daysInMonth,
                            })
                            .toString()
                        : null;
                    }}
                  />
                {:else if rule.frequency === "yearly"}<input
                    type="number"
                    min="1"
                    max="9999"
                    placeholder={tr("forever")}
                    value={rule.endDate?.slice(0, 4) || ""}
                    onchange={(e) =>
                      (rule.endDate = e.currentTarget.value
                        ? e.currentTarget.value + "-12-31"
                        : null)}
                  />
                {:else}<input type="date" bind:value={rule.endDate} />{/if}
              </label>
              <small>
                {tr("next_three")}
                {rule.basis === "completed" ? "(" + tr("estimate") + ")" : ""} · {dates(
                  edit,
                  start,
                ).join(" · ") || tr("invalid")}
              </small>
              <label>
                {tr("from_completion")}<input
                  type="checkbox"
                  checked={edit.recurrence.basis === "completed"}
                  onchange={(e) =>
                    (edit!.recurrence!.basis = e.currentTarget.checked
                      ? "completed"
                      : "scheduled")}
                />
              </label>
              {#if edit.recurrence.frequency === "weekly"}
                <div class="actions">
                  {#each [1, 2, 3, 4, 5, 6, 7] as n (n)}<label>
                      {new Intl.DateTimeFormat(zh ? "zh-CN" : "en", {
                        weekday: "narrow",
                      }).format(new Date(2024, 0, n))}<input
                        type="checkbox"
                        checked={edit.recurrence.weekdays?.includes(n)}
                        onchange={(e) =>
                          (edit!.recurrence!.weekdays = e.currentTarget.checked
                            ? [...(edit!.recurrence!.weekdays || []), n]
                            : edit!.recurrence!.weekdays?.filter(
                                (w) => w !== n,
                              ))}
                      />
                    </label>{/each}
                </div>
              {/if}
            {/if}
            <textarea
              class="textarea"
              placeholder={tr("notes")}
              bind:value={edit.notes}></textarea>
            <button
              class="action"
              onclick={() => {
                if (edit)
                  void change(
                    crypto.randomUUID(),
                    {
                      listId: edit.listId,
                      title: edit.title,
                      notes: edit.notes,
                      important: edit.important,
                      dueDate: edit.dueDate,
                      tagIds: $state.snapshot(edit.tagIds),
                      steps: $state.snapshot(edit.steps),
                    },
                    "create",
                  );
              }}
            >
              <Copy size={16} />{tr("copy_task")}
            </button>
          {:else}
            <input type="color" bind:value={edit.color} /><input
              class="input"
              placeholder="☰"
              bind:value={edit.icon}
            /><input
              class="input"
              placeholder={tr("group_name")}
              bind:value={edit.group}
            />
          {/if}
          <div class="actions save-bar">
            <button class="btn btn-primary" onclick={save}>{tr("save")}</button>
            {#if items.some((i) => i.id === edit?.id)}<button
                onclick={() => remove([edit!.id])}
                aria-label={tr("delete_task")}
              >
                <Trash2 size={18} />
              </button>{/if}
          </div>
        {:else}
          <h2>{tr("settings")}</h2>
          <section>
            <h3>{tr("account_sync")}</h3>
            <strong class="identity">
              <span aria-hidden="true">
                {user.Name.slice(0, 1).toUpperCase()}
              </span>{user.Name}
            </strong>
            <small>
              {tr("pending")} · {pending}<br />{tr("last_sync")} · {lastSync}
            </small>
            <Access
              {user}
              {tr}
              close={() => (prefs = false)}
              refresh={sync}
              fail={show}
            />
          </section>
          <section>
            <h3>{tr("appearance")}</h3>
            <label>
              <Languages size={18} />{tr("language")}<select
                bind:value={language}
              >
                <option value="">{tr("system_lang")}</option><option
                  value="zh-CN"
                >
                  简体中文
                </option><option value="en">English</option>
              </select>
            </label><button
              role="switch"
              aria-checked={dark}
              onclick={() => (dark = !dark)}
            >
              {#if dark}<Moon size={18} />{:else}<Sun size={18} />{/if}
              {zh ? "深色模式" : "Dark mode"}<span class="track"></span>
            </button>
          </section>
          <section>
            <h3>{tr("data_settings")}</h3>
            <button onclick={() => download("json")}>
              {tr("export_data")} JSON
            </button><button onclick={() => download("csv")}>
              {tr("export_data")} CSV
            </button>
            <label>
              {tr("import_data")}<input
                type="file"
                accept=".csv,.json"
                onchange={(e) => transfer(e.currentTarget.files?.[0])}
              />
            </label>
          </section>
          <section>
            <h3>{tr("spaces")}</h3>
            {#each lists as list (list.id)}
              <details>
                <summary>{label(list)}</summary>
                {#if list.id === user.Inbox || roles[list.id] === "owner"}
                  <button onclick={() => share(list.id)}>{tr("share")}</button>
                {/if}
                <Access
                  {user}
                  list={list.id}
                  owner={list.id === user.Inbox || roles[list.id] === "owner"}
                  {tr}
                  close={() => (prefs = false)}
                  refresh={sync}
                  fail={show}
                />
              </details>
            {/each}
            {#key user.ID}<Webhooks {user} {lists} {zh} fail={show} />{/key}
            <button
              onclick={async () => {
                const token = await ask(tr("token"), "token");
                if (token)
                  try {
                    await api("accept", { token }, user?.ID);
                    void sync();
                  } catch (e) {
                    show(e);
                  }
              }}
            >
              {tr("accept")}
            </button>
            {#if install}<button onclick={() => install?.prompt()}>
                {tr("install")}
              </button>{/if}
            {#if update}<button onclick={() => updateApp(true)}>
                {tr("update")}
              </button>{/if}
          </section>
          {#if user.Admin}<section>
              <h3>{zh ? "服务器管理" : "Server administration"}</h3>
              <button
                onclick={async () => {
                  try {
                    const r = await api<{ file: string }>(
                      "admin/backup",
                      {},
                      user?.ID,
                    );
                    await ask(tr("backup"), "result", r.file);
                  } catch (e) {
                    show(e);
                  }
                }}
              >
                {tr("backup")}
              </button>
              <button
                onclick={async () => {
                  try {
                    const r = await api<{ token: string }>(
                      "invite",
                      {},
                      user?.ID,
                    );
                    await ask(tr("token"), "result", r.token);
                  } catch (e) {
                    show(e);
                  }
                }}
              >
                {tr("token")}
              </button>
              <label>
                {tr("registration")}<select
                  onchange={async (e) => {
                    const v = e.currentTarget.value;
                    if (!v) return;
                    try {
                      await api(
                        "admin/registration",
                        { open: v === "true" },
                        user?.ID,
                      );
                    } catch (e) {
                      show(e);
                    }
                  }}
                >
                  <option value="">—</option><option value="true">
                    {tr("enable")}
                  </option><option value="false">{tr("disable")}</option>
                </select>
              </label>
            </section>{/if}
          <button class="signout" onclick={logout}>{tr("logout")}</button>
          {#if conflicts.length}<h2>{tr("conflicts")}</h2>
            {#each conflicts as op (op.mutationId)}<pre>{JSON.stringify(
                  op.patch,
                  null,
                  2,
                )}</pre>
              <button
                onclick={async () => {
                  const t = items.find((i) => i.id === op.entityId);
                  if (!t || t.deletedAt) return;
                  await db!.change(t.id, op.patch, op.operation);
                  await db!.conflicts.delete(op.mutationId);
                  void sync();
                }}
              >
                {tr("apply_local")}
              </button><button
                onclick={() => db?.conflicts.delete(op.mutationId)}
              >
                {tr("delete_task")}
              </button>{/each}{/if}
        {/if}
      </aside>
    {/if}
  </div>
  {#if alertTask}<button
      class="toastmsg"
      onclick={() => {
        begin(alertTask!);
        alertTask = undefined;
      }}
    >
      {tr("reminder")} · {alertTask.title}
    </button>{/if}
  {#if undo.length}<button class="toastmsg" onclick={restore}>
      {tr("deleted")} · {tr("undo")}
    </button>{/if}
{/if}
