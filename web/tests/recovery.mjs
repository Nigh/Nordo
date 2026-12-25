import { chromium } from "playwright";
import { randomUUID } from "node:crypto";
import { mkdtempSync, readFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import assert from "node:assert/strict";
import { spawn, execFileSync } from "node:child_process";
import { once } from "node:events";
import { setTimeout as wait } from "node:timers/promises";
const dir = mkdtempSync(join(tmpdir(), "nordo-recovery-"));
const bin = "../dist/nordo-linux-amd64",
  url = "http://127.0.0.1:19835";
const browser = await chromium.launch({ executablePath: process.env.CHROME });
const page = await browser.newPage({ locale: "en-US" });
page.setDefaultTimeout(15000);
let proc;
async function until(test) {
  for (let i = 0; i < 160; i++) {
    if (await test()) return;
    await wait(250);
  }
  throw Error("Timeout");
}
async function start() {
  proc = spawn(bin, [
    "--host",
    "127.0.0.1",
    "--port",
    "19835",
    "--data-dir",
    dir,
  ]);
  await until(() =>
    fetch(url + "/readyz")
      .then((r) => r.ok)
      .catch(() => false),
  );
}
async function stop() {
  if (proc && proc.exitCode === null) {
    proc.kill();
    await once(proc, "exit");
  }
}
const api = async (path, data, client = page) => {
  const res = await client.request.fetch(url + "/api/v1/" + path, {
    method: data ? "POST" : "GET",
    headers: { "X-Nordo": "1" },
    data,
  });
  assert(res.ok(), path + " " + res.status());
  return res.json();
};
const pass = randomUUID();
const launch = async () => {
  await page.goto(url);
  await page.getByPlaceholder("Username").fill("Taylor");
  await page.getByPlaceholder(/Password/).fill(pass);
};
try {
  await start();
  await launch();
  await page
    .getByPlaceholder(/Invitation/)
    .fill(readFileSync(dir + "/setup-token", "utf8"));
  await page.getByText("Create administrator").click();
  await page.getByText("All Tasks").click();
  const add = page.getByPlaceholder("Add a task");
  await add.fill("Original");
  await add.press("Enter");
  await until(async () => (await api("tasks")).length === 1);
  const account = await api("auth/me");
  const list = randomUUID();
  await api("sync/push", {
    mutations: [
      {
        mutationId: randomUUID(),
        entityId: list,
        entityType: "list",
        deviceId: account.Device,
        baseVersion: 0,
        operation: "create",
        patch: { title: "Team" },
      },
    ],
  });
  const second = await browser.newPage({ locale: "en-US" });
  const code = await api("invite", {});
  await api(
    "auth/register",
    { token: code.token, username: "Sam", password: pass },
    second,
  );
  const share = await api("invite", { listId: list, role: "viewer" });
  await api("accept", { token: share.token }, second);
  await second.goto(url);
  await second.getByText("All Tasks").click();
  await second.locator("nav").getByText("Sam").click();
  const access = second.locator("aside summary").filter({ hasText: "Team" });
  await access.click();
  await second.getByText("Leave sharing").waitFor();
  assert.equal(await second.locator("nav").getByText("Team").count(), 0);
  assert.equal(await second.getByText("Original").count(), 0);
  await api("member", {
    userId: (await api("auth/me", null, second)).ID,
    listId: list,
    role: "",
  });
  await access.waitFor({ state: "detached" });
  await second.close();
  const backup = execFileSync(bin, ["backup", "--data-dir", dir], {
    encoding: "utf8",
  }).trim();
  await stop();
  await add.fill("During outage");
  await add.press("Enter");
  await page.getByText("During outage").waitFor();
  await page.reload();
  await page.getByText("All Tasks").click();
  await page.getByText("During outage").waitFor();
  execFileSync(bin, [
    "compact",
    "--change-retention-days",
    "0",
    "--data-dir",
    dir,
  ]);
  await start();
  await until(async () =>
    (await api("tasks")).some((t) => t.title === "During outage"),
  );
  console.log("Outage, restart, isolation and revocation passed");
  await stop();
  execFileSync(bin, ["restore", "--data-dir", dir, backup]);
  await start();
  await launch();
  await page.getByText("Sign in").click();
  await page.getByText("All Tasks").click();
  await page.getByText("Original", { exact: true }).waitFor();
  await page.getByText("During outage").waitFor({ state: "detached" });
  assert.equal((await api("tasks")).length, 1);
  console.log("Restored backup replaced stale browser snapshot");
  await add.fill("After restore");
  await add.press("Enter");
  await until(async () =>
    (await api("tasks")).some((t) => t.title === "After restore"),
  );
  const items = Array.from({ length: 10000 }, (_, i) => ({
    id: randomUUID(),
    title: "Benchmark " + i,
    entityType: "task",
    listId: account.Inbox,
    notes: "清单 " + i,
  }));
  const loaded = await api("import", { format: "nordo", version: 1, items });
  assert.equal(loaded.added, 10000);
  await page.getByText("Synced", { exact: true }).click();
  await until(async () =>
    page.evaluate(async () => {
      const names = await indexedDB.databases();
      const name = names.find((n) => n.name.startsWith("nordo-")).name;
      return new Promise((resolve) => {
        const req = indexedDB.open(name);
        req.onsuccess = () => {
          const db = req.result;
          const op = db.transaction("items").objectStore("items").count();
          op.onsuccess = () => {
            db.close();
            resolve(op.result >= 10004);
          };
        };
      });
    }),
  );
  const times = [];
  for (let i = 0; i < 20; i++) {
    const q = "Benchmark " + (9900 + i);
    const t = performance.now();
    await page.getByPlaceholder("Search tasks").fill(q);
    await page.getByText(q, { exact: true }).waitFor();
    times.push(performance.now() - t);
  }
  times.sort((a, b) => a - b);
  console.log("10k search with Playwright, median/P95 ms", times[9], times[18]);
  await page.getByPlaceholder("Search tasks").fill("");
  await page.getByText("Taylor").click();
  await page.getByText("Sign out").click();
  await page.getByPlaceholder("Username").fill("Sam");
  await page.getByPlaceholder(/Password/).fill(pass);
  await page.getByText("Sign in").click();
  await page.getByText("All Tasks").click();
  await page.getByText("No tasks here").waitFor();
  assert.equal(await page.getByText("Original").count(), 0);
  console.log("Account switch passed");
  await page.context().clearCookies();
  await page.reload();
  await page.getByPlaceholder("Username").waitFor();
  assert.equal(await page.evaluate(() => localStorage.account), undefined);
  await page.context().setOffline(true);
  await page.reload();
  await page.getByPlaceholder("Username").waitFor();
  console.log("Expired session stays locked offline");
} finally {
  await browser.close();
  await stop();
}
