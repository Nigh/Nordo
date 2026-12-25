<script lang="ts">
  import { ask } from "./ActionDialog.svelte";
  import { api, type User, type Item } from "./data";
  let {
    user,
    lists,
    zh,
    fail,
  }: { user: User; lists: Item[]; zh: boolean; fail: (e: unknown) => void } =
    $props();
  type Hook = {
    id: string;
    direction: string;
    listId: string;
    enabled: boolean;
    url: string;
    events: string[];
  };
  type Delivery = {
    id: string;
    event: string;
    status: string;
    attempts: number;
    created: number;
  };
  const events = [
    "task.created",
    "task.updated",
    "task.completed",
    "task.reopened",
    "task.deleted",
    "task.reminder",
    "task.overdue",
  ];
  const labels = ["新建", "修改", "完成", "重新打开", "删除", "提醒", "逾期"];
  let hooks = $state<Hook[]>([]),
    deliveries = $state<Delivery[]>([]);
  let direction = $state("in"),
    listId = $state(""),
    url = $state(""),
    selected = $state(["task.completed", "task.reminder"]);
  let secret = $state(""),
    history = $state(""),
    busy = $state(false);
  const endpoint = location.origin + "/api/v1/webhooks/tasks";
  function name(id: string) {
    const list = lists.find((l) => l.id === id);
    return list?.inbox
      ? zh
        ? "收件箱"
        : "Inbox"
      : (list?.title ?? id);
  }
  async function run(path = "", body?: unknown, method?: string) {
    if (busy) return;
    busy = true;
    secret = "";
    history = "";
    try {
      if (path || body) {
        const res = await api<{ token?: string; items?: Delivery[] }>(
          "webhooks" + path,
          body,
          user.ID,
          method,
        );
        secret = res.token ?? "";
        if (res.items) {
          history = path;
          deliveries = res.items;
        }
      }
      hooks = (await api<{ items: Hook[] }>("webhooks", undefined, user.ID))
        .items;
    } catch (e) {
      fail(e);
    } finally {
      busy = false;
    }
  }
</script>

<details
  ontoggle={(e) => {
    if (e.currentTarget.open) void run();
    else secret = "";
  }}
>
  <summary>Webhook</summary>
  <fieldset disabled={busy}>
    <select aria-label="Direction" bind:value={direction}>
      <option value="in">
        {zh ? "接收 · 新建任务" : "Receive · Create tasks"}
      </option>
      <option value="out">
        {zh ? "发送 · 任务通知" : "Send · Task events"}
      </option>
    </select>
    <select aria-label={zh ? "保存位置" : "Destination"} bind:value={listId}>
      <option value="">{zh ? "选择保存位置" : "Choose destination"}</option>
      {#each lists as list (list.id)}<option value={list.id}>
          {name(list.id)}
        </option>{/each}
    </select>
    {#if direction === "out"}
      <input
        type="url"
        placeholder="https://…"
        aria-label="Webhook URL"
        bind:value={url}
      />
      {#each events as event, i (event)}
        <label>
          <input type="checkbox" bind:group={selected} value={event} />
          {zh ? labels[i] : event}
        </label>
      {/each}
    {:else}
      <code>POST {endpoint}</code>
      <code>Authorization: Bearer &lt;token&gt;</code>
      <code>{'{"title":"…"}'}</code>
    {/if}
    <button
      disabled={!listId ||
        (direction === "out" &&
          (!url.startsWith("https://") || !selected.length))}
      onclick={() => run("", { direction, listId, url, events: selected })}
    >
      {zh ? "创建 Webhook" : "Create webhook"}
    </button>
    {#if secret}
      <strong>
        {zh ? "请立即复制，令牌仅显示一次" : "Copy now. Token shown once."}
      </strong>
      <code>{secret}</code>
    {/if}
    {#each hooks as h (h.id)}
      <hr />
      <strong>
        {h.direction === "in" ? "↓" : "↑"}
        {name(h.listId)} · {h.id.slice(0, 8)}
      </strong>
      {#if h.direction === "out"}<small>
          {h.url} · {h.events.join(", ")}
        </small>{/if}
      <button onclick={() => run("/" + h.id, { enabled: !h.enabled }, "PATCH")}>
        {h.enabled ? (zh ? "停用" : "Disable") : zh ? "启用" : "Enable"}
      </button>
      <button
        onclick={async () => {
          if (
            await ask(
              zh ? "原令牌将立即失效，继续？" : "Invalidate current token?",
            )
          )
            void run("/" + h.id + "/rotate", {});
        }}
      >
        {zh ? "重置令牌" : "Rotate token"}
      </button>
      {#if h.direction === "out"}
        <button
          disabled={!h.enabled}
          onclick={() => run("/" + h.id + "/test", {})}
        >
          {zh ? "发送测试" : "Send test"}
        </button>
        <button onclick={() => run("/" + h.id + "/deliveries")}>
          {zh ? "投递记录" : "Deliveries"}
        </button>
        {#if history === "/" + h.id + "/deliveries"}
          {#each deliveries as d (d.id)}<small>
              {new Date(d.created * 1000).toLocaleString()} · {d.event} · {d.status}
              ×{d.attempts}
            </small>
          {:else}<small>—</small>{/each}
        {/if}
      {/if}
      <button
        onclick={async () => {
          if (await ask(zh ? "删除 Webhook？" : "Delete webhook?"))
            void run("/" + h.id, undefined, "DELETE");
        }}
      >
        {zh ? "删除" : "Delete"}
      </button>
    {/each}
  </fieldset>
</details>

<style>
  summary {
    cursor: pointer;
    padding: 12px 0;
    font-weight: 600;
  }
  fieldset {
    border: 0;
    margin: 0;
    padding: 0;
    min-width: 0;
  }
  code,
  small,
  strong {
    display: block;
    overflow-wrap: anywhere;
    margin: 8px 0;
  }
  code {
    user-select: all;
  }
  label {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    margin: 4px;
  }
</style>
