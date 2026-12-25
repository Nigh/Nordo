<script lang="ts">
  import { ask } from "./ActionDialog.svelte";
  import { api, type User } from "./data";
  import type strings from "./strings.json";
  let {
    user,
    list,
    owner,
    tr,
    close,
    refresh,
    fail,
  }: {
    user: User;
    list?: string;
    owner?: boolean;
    tr: (key: keyof typeof strings) => string;
    close: () => void;
    refresh: () => Promise<void>;
    fail: (e: unknown) => void;
  } = $props();
  let members = $state<Record<string, string>>({}),
    devices = $state<Record<string, string>>({}),
    users = $state<Record<string, string>>({});
  async function run(action: () => Promise<void>) {
    try {
      await action();
    } catch (e) {
      fail(e);
    }
  }
  async function entries(path: string, body?: unknown) {
    return (await api<{ items: Record<string, string> }>(path, body, user.ID))
      .items;
  }
  async function member(id: string, role: string) {
    if (!role && !(await ask(tr("confirm")))) return;
    await api("member", { listId: list, userId: id, role }, user.ID);
    await refresh();
    if (id === user.ID) close();
    else members = await entries("members", { listId: list });
  }
  async function password(id?: string) {
    const password = await ask(tr("password"), "password");
    if (!password) return;
    await api(
      id ? "admin/reset" : "auth/password",
      { userId: id, password },
      user.ID,
    );
    if (!id || user.ID === id) location.reload();
  }
</script>

{#if list && owner}
  <button
    onclick={() =>
      run(async () => {
        members = await entries("members", { listId: list });
      })}
  >
    {tr("members")}
  </button>
  {#each Object.entries(members) as [id, role] (id)}
    <small>{id}</small>
    {#if role !== "owner"}
      <select
        aria-label={tr("members")}
        value={role}
        onchange={(e) => run(() => member(id, e.currentTarget.value))}
      >
        <option value="editor">{tr("editor")}</option><option value="viewer">
          {tr("viewer")}
        </option>
      </select>
      <button onclick={() => run(() => member(id, ""))}>{tr("revoke")}</button>
    {/if}
  {/each}
{:else if list}
  <button onclick={() => run(() => member(user.ID, ""))}>{tr("leave")}</button>
{:else}
  <button onclick={() => run(() => password())}>{tr("change_password")}</button>
  <button
    onclick={() =>
      run(async () => {
        devices = await entries("devices");
      })}
  >
    {tr("device")}
  </button>
  {#each Object.entries(devices) as [id, last] (id)}
    <small>{id} · {new Date(Number(last) * 1000).toLocaleString()}</small>
    <button
      onclick={() =>
        run(async () => {
          await api("devices/revoke", { deviceId: id }, user.ID);
          if (id === user.Device) location.reload();
          else devices = await entries("devices");
        })}
    >
      {tr("revoke")}
    </button>
  {/each}
  {#if user.Admin}
    <button
      onclick={() =>
        run(async () => {
          users = await entries("admin/users");
        })}
    >
      {tr("reset_password")}
    </button>
    {#each Object.entries(users) as [id, name] (id)}
      <button onclick={() => run(() => password(id))}>
        {name} · {tr("reset_password")}
      </button>
    {/each}
  {/if}
{/if}
