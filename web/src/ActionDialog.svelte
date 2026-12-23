<script module lang="ts">
  type Kind = "confirm" | "password" | "token" | "result" | "role";
  let request = $state<{
    title: string;
    kind: Kind;
    value: string;
    finish: (value: string) => void;
  }>();
  export function ask(title: string, kind: Kind = "confirm", value = "") {
    return new Promise<string>((finish) => {
      request?.finish("");
      request = { title, kind, value, finish };
    });
  }
</script>

<script lang="ts">
  import type strings from "./strings.json";
  let { tr }: { tr: (key: keyof typeof strings) => string } = $props();
  function open(node: HTMLDialogElement) {
    node.showModal();
    node.querySelector("input")?.select();
    return () => node.close();
  }
  function done(value = "") {
    request?.finish(value);
    request = undefined;
  }
</script>

{#if request}
  <dialog {@attach open} aria-labelledby="question" oncancel={() => done()}>
    <form
      onsubmit={(e) => {
        e.preventDefault();
        if (request) done(request.kind === "confirm" ? "yes" : request.value);
      }}
    >
      <h2 id="question">{request.title}</h2>
      {#if request.kind === "role"}
        {#each ["viewer", "editor"] as const as role (role)}
          <button type="button" class="btn" onclick={() => done(role)}>
            {tr(role)}
          </button>
        {/each}
      {:else if request.kind !== "confirm"}
        <input
          class="input"
          aria-labelledby="question"
          type={request.kind === "password" ? "password" : "text"}
          autocomplete={request.kind === "password" ? "new-password" : "off"}
          readonly={request.kind === "result"}
          bind:value={request.value}
        />
      {/if}
      <footer>
        <button type="button" class="btn btn-ghost" onclick={() => done()}>
          {tr(request.kind === "result" ? "close" : "cancel")}
        </button>
        {#if request.kind !== "role" && request.kind !== "result"}
          <button
            class="btn btn-primary"
            disabled={request.kind !== "confirm" && !request.value.trim()}
          >
            {tr("confirm")}
          </button>
        {/if}
      </footer>
    </form>
  </dialog>
{/if}

<style>
  dialog {
    margin: auto;
    width: min(390px, 92vw);
    max-height: 85dvh;
    padding: 24px;
    border-radius: 20px;
    background: var(--color-base-100);
    color: inherit;
    box-shadow: 0 20px 80px #0003;
  }
  dialog::backdrop {
    background: #101f2b75;
    backdrop-filter: blur(3px);
  }
  form {
    display: grid;
    gap: 16px;
    grid-template-columns: minmax(0, 1fr);
  }
  h2 {
    white-space: pre-line;
    overflow-wrap: anywhere;
  }
  input {
    width: 100%;
  }
  footer {
    display: flex;
    justify-content: flex-end;
    gap: 8px;
  }
</style>
