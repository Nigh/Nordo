<script lang="ts">
  import ActionDialog, { ask } from "./ActionDialog.svelte";
  import { onMount } from "svelte";
  import { liveQuery } from "dexie";
  import { registerSW } from "virtual:pwa-register";
  import { Temporal } from "@js-temporal/polyfill";
  import {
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
    Local,
    api,
    today,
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
    ["overdue", Clock],
    ["suggestions", Lightbulb],
  ] as const;
  let zh = $state((localStorage.lang || navigator.language).startsWith("zh"));
  let dark = $state(
    localStorage.mode
      ? localStorage.mode === "dark"
      : matchMedia("(prefers-color-scheme:dark)").matches,
  );
  function tr(k: Key) {
    return strings[k][zh ? 1 : 0];
  }
  $effect(() => {
    document.documentElement.lang = localStorage.lang = zh ? "zh-CN" : "en";
    document.documentElement.dataset.theme = dark ? "xianii" : "xianii-light";
    localStorage.mode = dark ? "dark" : "light";
  });
  let db = $state.raw<Local>(),
    user = $state.raw<User>(),
    items = $state.raw<Item[]>([]),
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
    checked = $state<string[]>([]),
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
    drag = "",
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
    if (view || query) limit = 100;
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
  const selected = $derived(lists.find((i) => i.id === view));
  const filtered = $derived.by(() => {
    const q = query.trim().toLowerCase();
    return tasks
      .filter((t) => {
        if (q)
          return [t.title, t.notes, ...(t.steps || []).map((s) => s.title)]
            .join(" ")
            .toLowerCase()
            .includes(q);
        const mine = personal.get(t.id)?.myDayDate;
        switch (view) {
          case "day":
            return mine === day;
          case "important":
            return t.important && !t.completed;
          case "planned":
            return t.dueDate && !t.completed;
          case "all_tasks":
            return true;
          case "completed":
            return t.completed;
          case "overdue":
            return overdue(t);
          case "suggestions":
            return (
              !t.completed &&
              mine !== day &&
              (mine ===
                Temporal.PlainDate.from(day).subtract({ days: 1 }).toString() ||
                (t.dueDate &&
                  t.dueDate >= day &&
                  t.dueDate <=
                    Temporal.PlainDate.from(day).add({ days: 7 }).toString()))
            );
          default:
            return t.listId === view;
        }
      })
      .sort(
        (a, b) => Number(!!a.completed) - Number(!!b.completed) || order(a, b),
      );
  });
  function order(a: Item, b: Item) {
    return (
      (a.sortKey || "").localeCompare(b.sortKey || "") ||
      a.id.localeCompare(b.id)
    );
  }
  function label(l: Item) {
    return l.inbox ? tr("inbox") : l.title;
  }
  function show(e: unknown) {
    error =
      tr("failed") +
      (e instanceof Error && /^\d+$/.test(e.message) ? " · " + e.message : "");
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
      lastSync = new Date().toLocaleString();
      status = "synced";
    } catch (e) {
      status = "offline";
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
      ]),
    ).subscribe(([a, b, n]) => {
      items = a;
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
        const task = tasks.find((t) => t.id === pref.taskId && !t.completed);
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
      const listId = selected?.id || owner.Inbox;
      await local.transaction("rw", local.items, local.pending, async () => {
        await local.change(
          id,
          {
            title,
            listId,
            sortKey: Date.now().toString(),
            important: active === "important",
          },
          "create",
        );
        if (active === "day")
          await local.personal({ id, listId } as Item, { myDayDate: day });
      });
      if (active !== "day" && !selected && active !== "important")
        view = "all_tasks";
      draft = "";
      query = "";
      void sync();
    } catch (e) {
      show(e);
    }
  }
  async function remove(ids: string[]) {
    if (ids.some((id) => listIds.has(id)) && !(await ask(tr("confirm_delete"))))
      return;
    for (const id of ids) await change(id, {}, "delete");
    checked = [];
    edit = undefined;
    undo = ids;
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
      if (
        t.recurrence &&
        t.dueDate &&
        (!t.recurrence.monthDay || t.dueDate !== old?.dueDate)
      )
        t.recurrence.monthDay = Number(t.dueDate.slice(-2));
    }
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
        );
      edit = undefined;
      void sync();
    } catch (e) {
      show(e);
    }
  }
  function toggle(t: Item) {
    void change(t.id, {}, t.completed ? "reopen" : "complete");
  }
  async function move(target: string) {
    if (!drag || drag === target) return;
    const group = filtered.filter((t) => t.id !== drag);
    const index = group.findIndex((t) => t.id === target);
    const a = Number(group[index - 1]?.sortKey || 0),
      b = Number(group[index]?.sortKey || 0);
    if (b - a > 1)
      await change(drag, {
        sortKey: String(Math.floor((a + b) / 2)).padStart(13, "0"),
      });
    else {
      group.splice(
        index,
        0,
        tasks.find((t) => t.id === drag)!,
      );
      for (const [i, t] of group.entries())
        await change(t.id, {
          sortKey: String((i + 1) * 10000).padStart(13, "0"),
        });
    }
    drag = "";
  }
  function key(e: KeyboardEvent) {
    if (document.querySelector("dialog[open]")) return;
    if (e.key === "Escape") {
      prefs = menu = false;
      edit = undefined;
      checked = [];
      query = "";
    }
    if (e.isComposing || !(e.metaKey || e.ctrlKey)) return;
    if (e.key === "k") {
      e.preventDefault();
      menu = true;
      setTimeout(() => search?.focus(), 0);
    }
    if (e.key === "Enter" && edit?.entityType === "task") toggle(edit);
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
  async function shift(item: Item, by: number) {
    const group = item.entityType === "list" ? lists : filtered;
    const other = group[group.findIndex((t) => t.id === item.id) + by];
    if (!other) return;
    await change(item.id, { sortKey: other.sortKey || "0000000000000" });
    await change(other.id, { sortKey: item.sortKey || "0000000000000" });
    edit = undefined;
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

<ActionDialog {tr} />
<svelte:window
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
      {#each nav as [id, Icon] (id)}
        <button
          class={{ active: !query && view === id }}
          onclick={() => {
            query = "";
            checked = [];
            menu = false;
            view = id;
            edit = undefined;
          }}
        >
          <Icon size={18} />{tr(id)}
        </button>
      {/each}
      <hr />
      <div class="scroll">
        {#each lists as l, i (l.id)}
          {#if l.group && lists[i - 1]?.group !== l.group}<h3>
              {l.group}
            </h3>{/if}
          <button
            class={{ active: view === l.id }}
            onclick={() => {
              query = "";
              checked = [];
              view = l.id;
              menu = false;
              edit = undefined;
            }}
          >
            <span style:color={l.color || "inherit"}>
              {l.icon || "☰"}
            </span>{label(l)}
          </button>
        {/each}
        <button
          onclick={() => {
            const id = crypto.randomUUID();
            begin({
              id,
              title: "",
              listId: id,
              version: 0,
              entityType: "list",
              sortKey: Date.now().toString(),
            });
            menu = false;
          }}
        >
          <Plus size={18} />{tr("new_list")}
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
          {query ? tr("search") : selected ? label(selected) : tr(view as Key)}
        </h1>
        {#if selected && !selected.inbox}<button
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
      {#if checked.length}
        <section class="actions">
          <button
            onclick={() => {
              for (const id of checked) void change(id, {}, "complete");
              checked = [];
            }}
          >
            {tr("done")}
          </button>
          <select
            onchange={(e) => {
              for (const id of checked)
                void change(id, { listId: e.currentTarget.value });
              checked = [];
            }}
          >
            <option value="">
              {tr("move")}
            </option>{#each lists as l (l.id)}<option value={l.id}>
                {label(l)}
              </option>{/each}
          </select>
          <button onclick={() => remove(checked)}>{tr("delete_task")}</button>
        </section>
      {/if}
      <div class="scroll">
        {#each filtered.slice(0, limit) as t (t.id)}
          <div
            class={["task", { done: t.completed, active: t.id === edit?.id }]}
            role="group"
            draggable="true"
            ondragstart={() => (drag = t.id)}
            ondragover={(e) => e.preventDefault()}
            ondrop={() => move(t.id)}
          >
            <label class="grip">
              <GripVertical size={14} /><input
                type="checkbox"
                aria-label={t.title}
                value={t.id}
                bind:group={checked}
              />
            </label>
            <input
              type="checkbox"
              class="completion"
              checked={!!t.completed}
              onchange={() => toggle(t)}
              aria-label={tr("done") + " " + t.title}
            />
            <button class="name" onclick={() => begin(t)}>
              <span>{t.title}</span>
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
              <Star size={19} fill={t.important ? "currentColor" : "none"} />
            </button>
          </div>
        {:else}<div class="empty">
            <CheckCircle size={36} />{tr("empty")}
          </div>{/each}
        {#if filtered.length > limit}<button onclick={() => (limit += 100)}>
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
          {#if items.some((t) => t.id === edit?.id)}<div class="actions">
              <button onclick={() => shift(edit!, -1)}>
                {tr("sort_up")}
              </button><button onclick={() => shift(edit!, 1)}>
                {tr("sort_down")}
              </button>
            </div>{/if}
          <input
            class="title"
            placeholder={tr("add")}
            bind:value={edit.title}
          />
          {#if edit.entityType === "task"}
            <select class="select" bind:value={edit.listId}>
              {#each lists as l (l.id)}<option value={l.id}>
                  {label(l)}
                </option>{/each}
            </select>
            <button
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
            </button>
            {#each edit.steps || [] as s (s.id)}<label>
                <input type="checkbox" bind:checked={s.completed} /><input
                  class="input"
                  bind:value={s.title}
                /><button
                  aria-label={tr("delete_task") + " " + s.title}
                  onclick={() =>
                    (edit!.steps = edit!.steps?.filter(
                      (step) => step.id !== s.id,
                    ))}
                >
                  ×
                </button>
              </label>{/each}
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
              {tr("due")}<input type="date" bind:value={edit.dueDate} />
            </label>
            <label>
              {tr("time")}<input type="time" bind:value={edit.dueTime} />
            </label>
            <label>
              {tr("reminder")}<input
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
            </label>
            <small>{tr("active_only")}</small>
            <label>
              {tr("repeat")}<select
                value={edit.recurrence?.frequency || "none"}
                onchange={(e) => {
                  const frequency = e.currentTarget.value;
                  edit!.recurrence =
                    frequency === "none"
                      ? null
                      : { frequency, timeZone: Temporal.Now.timeZoneId() };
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
            {#if edit.recurrence}
              <input
                class="input"
                aria-label={tr("interval")}
                placeholder={tr("interval")}
                type="number"
                min="1"
                max="999"
                bind:value={edit.recurrence.interval}
              />
              <label>
                {tr("end_date")}<input
                  type="date"
                  bind:value={edit.recurrence.endDate}
                />
              </label>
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
              {#if edit.recurrence.frequency === "monthly"}<label>
                  {tr("last_day")}<input
                    type="checkbox"
                    bind:checked={edit.recurrence.lastDayOfMonth}
                  />
                </label>{/if}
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
            {#if edit.version}<button onclick={() => share(edit!.id)}>
                {tr("share")}
              </button><Access
                {user}
                list={edit.id}
                {tr}
                close={() => (edit = undefined)}
                refresh={sync}
                fail={show}
              />{/if}
          {/if}
          <div class="actions">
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
            <button class="language" onclick={() => (zh = !zh)}>
              <Languages size={18} />{zh ? "English" : "简体中文"}
            </button><button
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
