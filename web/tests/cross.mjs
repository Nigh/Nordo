import { chromium } from "playwright";
import { spawn, execFileSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import { setTimeout as wait } from "node:timers/promises";
import assert from "node:assert/strict";
const box = "nordo-test-avd";
const run = (...args) =>
  execFileSync("docker", ["exec", box, ...args], { encoding: "utf8" }).trim();
const adb = (...args) => run("adb", ...args);
const shell = (cmd) => adb("shell", cmd);
const base = "http://127.0.0.1:19832";
const pass = randomUUID();
const data = run("mktemp", "-d");
const browser = await chromium.launch({ executablePath: process.env.CHROME });
const page = await browser.newPage({ locale: "en-US" });
const server = spawn("docker", [
  "exec",
  box,
  "dist/nordo-linux-amd64",
  "--port",
  "19832",
  "--data-dir",
  data,
]);
async function until(predicate) {
  for (let i = 0; i < 100; i++) {
    if (await predicate()) return;
    await wait(200);
  }
  throw Error("Timed out waiting for both clients");
}
try {
  await until(() =>
    fetch(base + "/readyz")
      .then((r) => r.ok)
      .catch(() => false),
  );
  adb("reverse", "tcp:19832", "tcp:19832");
  adb("install", "-r", "android/app/build/outputs/apk/debug/app-debug.apk");
  adb(
    "install",
    "-r",
    "android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk",
  );
  const app = "io.github.nigh.nordo";
  const file = (cmd) => shell("run-as " + app + ' sh -c "' + cmd + '"');
  file("rm -f files/resume-sync files/pending-ready");
  await page.goto(base);
  await page.getByPlaceholder("Username").fill("tester");
  await page.getByPlaceholder(/Password/).fill(pass);
  await page
    .getByPlaceholder(/Invitation/)
    .fill(run("cat", data + "/setup-token"));
  await page.getByText("Create administrator").click();
  await page.getByText("All Tasks").click();
  const add = page.getByPlaceholder("Add a task");
  const row = (name) =>
    page
      .locator(".task")
      .filter({ has: page.getByText(name, { exact: true }) });
  const snapshot = async () =>
    (await (await page.request.get(base + "/api/v1/sync/snapshot")).json())
      .changes;
  for (const name of [
    "Recurring",
    "Merge",
    "Conflict",
    "Delete",
    "Android",
    "Web",
    "Order A",
    "Order B",
    "Order C",
  ]) {
    await add.fill(name);
    await add.press("Enter");
    await row(name).waitFor();
  }
  await row("Recurring").locator(".name").click();
  await page.locator("aside label select").selectOption("daily");
  await page.getByText("Save", { exact: true }).click();
  await until(async () => (await snapshot()).some((t) => t.recurrence));
  const order = async () =>
    (await page.locator(".task .name > span").allTextContents())
      .map((text) => text.trim()).filter((text) => text.startsWith("Order "));
  const stable = (changes) => changes.filter((t) => t.title?.startsWith("Order "))
    .map(({ id, sortKey, version }) => [id, sortKey, version]).sort();
  const initial = stable(await snapshot());
  assert.equal(initial.length, 3);
  const grip = (name) => row(name).getByRole("button", { name: /Reorder/ });
  await grip("Order C").click();
  await grip("Order A").click();
  await until(async () => (await order()).join() === "Order C,Order A,Order B");
  const test = spawn("docker", [
    "exec",
    box,
    "adb",
    "shell",
    "am",
    "instrument",
    "-w",
    "-e",
    "class",
    app + ".CrossDeviceTest",
    "-e",
    "base",
    base,
    "-e",
    "pass",
    pass,
    app + ".test/androidx.test.runner.AndroidJUnitRunner",
  ]);
  let result = "";
  test.stdout.on("data", (d) => (result += d));
  const done = new Promise((resolve) => test.on("exit", resolve));
  await until(
    () =>
      file("if test -f files/pending-ready; then echo ready; fi") === "ready",
  );
  for (const name of ["Merge", "Web"])
    await row(name).getByLabel("Important").click();
  await row("Recurring").getByLabel("Complete Recurring").click();
  await row("Conflict").locator(".name").click();
  await page.locator("aside .title").fill("Web title");
  await page.getByText("Save", { exact: true }).click();
  await row("Delete").locator(".name").click();
  await page.locator("aside").getByLabel("Delete", { exact: true }).click();
  await until(async () =>
    (await snapshot()).some((t) => t.title === "Delete" && t.deletedAt),
  );
  file("touch files/resume-sync");
  await done;
  console.log(result);
  assert.match(result, /OK \(1 test\)/);
  const final = await snapshot();
  assert.equal(final.filter((t) => t.title === "Recurring").length, 2);
  assert.equal(
    final.filter((t) => t.title === "Recurring" && !t.completed).length,
    1,
  );
  assert(final.some((t) => t.title === "Android" && t.important));
  assert(
    final.some(
      (t) => t.title === "Merge" && t.notes === "Android change" && t.important,
    ),
  );
  await until(
    async () =>
      (await row("Android").locator('svg[fill="currentColor"]').count()) > 0,
  );
  assert.deepEqual(stable(final), initial);
  assert.deepEqual(await order(), ["Order C", "Order A", "Order B"]);
  console.log("Cross-device convergence passed");
} finally {
  await browser.close();
  adb("reverse", "--remove", "tcp:19832");
  run(
    "sh",
    "-c",
    'for p in /proc/[0-9]*; do if [ "$(readlink "$p/exe")" = /workspace/dist/nordo-linux-amd64 ]; then kill "${p##*/}"; fi; done',
  );
  server.kill();
}
