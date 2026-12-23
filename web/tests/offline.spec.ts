import { test, expect } from "@playwright/test";
import { readFileSync } from "node:fs";
import { randomUUID } from "node:crypto";
test("setup, persist, reload offline, reconnect and logout", async ({
  page,
  context,
}) => {
  page.on("pageerror", (e) => console.error(e.message));
  await page.goto("/");
  await page.getByPlaceholder("Username").fill("Alex");
  await page.getByPlaceholder(/Password/).fill(randomUUID());
  await page
    .getByPlaceholder(/Invitation/)
    .fill(readFileSync(process.env.TEST_DIR + "/setup-token", "utf8"));
  await page.getByText("Create administrator").click();
  const add = page.getByPlaceholder("Add a task");
  await expect(add).toBeVisible();
  const manifest = await page.evaluate(async () => {
    const worker = await navigator.serviceWorker.ready;
    await worker.update();
    const href =
      document.querySelector<HTMLLinkElement>("link[rel=manifest]")!.href;
    return (await fetch(href)).json();
  });
  expect(manifest.display).toBe("standalone");
  expect(manifest.icons).toEqual(
    expect.arrayContaining([
      expect.objectContaining({ sizes: "192x192" }),
      expect.objectContaining({ purpose: "maskable" }),
    ]),
  );
  for (const text of [
    "Review the release notes",
    "Book train tickets",
    "Pick up coffee beans",
  ]) {
    await add.fill(text);
    await add.press("Enter");
    await expect(page.getByText(text)).toBeVisible();
  }
  await page.getByLabel("Important", { exact: true }).first().click();
  await expect(page.getByText("Synced")).toBeVisible();
  await page.reload();
  await expect(page.getByText("Book train tickets")).toBeVisible();
  if (!process.env.BROWSER)
    await page.screenshot({ path: "../docs/screenshots/web.png" });
  await page.setViewportSize({ width: 390, height: 844 });
  if (!process.env.BROWSER)
    await page.screenshot({ path: "../docs/screenshots/mobile.png" });
  await context.setOffline(true);
  await page.reload();
  await expect(page.getByText("Book train tickets")).toBeVisible();
  await add.fill("Offline addition");
  await add.press("Enter");
  await expect(page.getByText("Offline addition")).toBeVisible();
  await context.setOffline(false);
  await expect
    .poll(async () =>
      JSON.stringify(
        await (
          await context.request.get(
            "http://127.0.0.1:19831/api/v1/sync/snapshot",
          )
        ).json(),
      ),
    )
    .toContain("Offline addition");
  expect(
    await page.evaluate(async () =>
      (
        await Promise.all(
          (await caches.keys()).map(async (k) =>
            (await (await caches.open(k)).keys()).map((r) => r.url),
          ),
        )
      )
        .flat()
        .filter((u) => u.includes("/api/")),
    ),
  ).toEqual([]);
  await page.getByRole("button", { name: "Lists" }).click();
  await page.getByText("Alex").click();
  const panel = page.locator("aside");
  await expect(panel.getByRole("switch")).toBeVisible();
  await panel.getByText("Change password").click();
  await expect(page.getByRole("dialog").locator("input")).toHaveAttribute(
    "type",
    "password",
  );
  await page.keyboard.press("Escape");
  await panel.getByRole("switch").click();
  await expect(panel.getByRole("switch")).toBeChecked();
  expect(await panel.evaluate((el) => el.scrollWidth <= el.clientWidth)).toBe(
    true,
  );
  await panel.getByRole("switch").click();
  const hooks = page
    .locator("details")
    .filter({ has: page.getByText("Webhook", { exact: true }) });
  await hooks.locator("summary").click();
  await hooks
    .getByLabel("List", { exact: true })
    .selectOption({ label: "Inbox" });
  await hooks.getByText("Create webhook").click();
  await expect(hooks.getByText("Rotate token")).toBeVisible();
  await hooks.getByText("Rotate token").click();
  await expect(page.getByRole("dialog")).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(page.getByRole("dialog")).toHaveCount(0);
  await expect(hooks).toBeVisible();
  const token = await hooks.locator("code").last().innerText();
  const receive = () =>
    context.request.post("/api/v1/webhooks/tasks", {
      headers: { Authorization: "Bearer " + token },
      data: { title: "Webhook check" },
    });
  expect((await receive()).status()).toBe(201);
  await hooks.getByText("Disable", { exact: true }).click();
  await expect(hooks.getByText("Enable", { exact: true })).toBeVisible();
  expect((await receive()).status()).toBe(401);
  await page.getByText("Sign out").click();
  await expect(page.getByPlaceholder("Username")).toBeVisible();
});
