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
  for (const width of [1366, 1440, 1920, 2560, 3440]) {
    await page.setViewportSize({ width, height: 900 });
    const shell = await page.locator(".shell").boundingBox();
    expect(shell?.width).toBe(1088);
    expect(shell?.x).toBe((width - 1088) / 2);
  }
  await page.getByText("Book train tickets", { exact: true }).click();
  await expect(page.locator("aside")).toBeVisible();
  expect((await page.locator(".shell").boundingBox())?.width).toBe(1480);
  await page.getByPlaceholder("Find or create a tag").fill("Travel");
  await page.getByPlaceholder("Find or create a tag").press("Enter");
  await expect(page.locator("aside").getByText("#Travel")).toHaveAttribute(
    "aria-pressed",
    "true",
  );
  await page.locator("aside").getByText("Doing", { exact: true }).click();
  await page.locator("aside").getByText("Save", { exact: true }).click();
  await expect(page.locator("main").getByText("#Travel")).toBeVisible();
  await expect(page.getByText("Synced")).toBeVisible();
  await page.reload();
  await expect(page.locator("main").getByText("#Travel")).toBeVisible();
  const detail = page.locator("aside");
  await page.getByText("Book train tickets", { exact: true }).click();
  const child = detail.getByPlaceholder(/Subtasks/);
  await child.fill("Find seats");
  await child.press("Enter");
  await detail.getByLabel("Tags Find seats").click();
  await detail.getByPlaceholder("Find or create a tag").fill("Rail");
  await detail.getByPlaceholder("Find or create a tag").press("Enter");
  await expect(detail.getByText("#Rail")).toHaveAttribute(
    "aria-pressed",
    "true",
  );
  await detail.getByText("Save", { exact: true }).click();
  await page.locator("nav").getByText("Rail").click();
  await expect(page.locator(".child")).toContainText("Find seats");
  await page.locator(".child input").check();
  await expect(page.locator(".child input")).toBeChecked();
  await page.locator("header").getByLabel("Settings").click();
  await detail.getByLabel("Delete", { exact: true }).click();
  await page
    .getByRole("button",{name:"Confirm",exact:true})
    .click();
  await expect(page.locator("h1")).toHaveText("Untagged");
  await expect(page.locator("nav").getByText("Rail")).toHaveCount(0);
  await page.locator("nav").getByText("Planned", { exact: true }).click();
  await expect(page.getByText(/No due date/)).toBeVisible();
  await page.getByText("Pick up coffee beans", { exact: true }).click();
  await detail.getByText("Not to Do", { exact: true }).click();
  await detail.getByText("Save", { exact: true }).click();
  await expect(
    page.locator("main").getByText("Pick up coffee beans"),
  ).toHaveCount(0);
  await page.locator("nav").getByText("Not to Do").click();
  await page.locator("main").getByText("Pick up coffee beans").click();
  await detail.getByText("To Do", { exact: true }).click();
  await detail.locator("label select").first().selectOption("monthly");
  await detail.locator("label select").nth(1).selectOption("ordinal");
  await detail.getByLabel("Week of month", { exact: true }).selectOption("2");
  await detail.getByLabel("Weekly", { exact: true }).selectOption("2");
  await detail.locator('input[type="month"]').fill("2035-12");
  await expect(detail.getByText(/Next dates/)).toContainText(/20[0-9]{2}-/);
  await detail.getByText("Save", { exact: true }).click();
  await expect(page.getByText("Synced")).toBeVisible();
  await expect
    .poll(async () => {
      const snapshot = await (
        await context.request.get("/api/v1/sync/snapshot")
      ).json();
      return snapshot.changes.find(
        (t: { title: string }) => t.title === "Pick up coffee beans",
      )?.recurrence;
    })
    .toMatchObject({
      frequency: "monthly",
      ordinal: 2,
      weekday: 2,
      endDate: "2035-12-31",
    });
  await page.locator("nav").getByText("My Day", { exact: true }).click();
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
  await page.getByRole("button", { name: "Navigation" }).click();
  await page.getByText("Alex").click();
  const panel = page.locator("aside");
  await expect(panel.getByRole("switch")).toBeVisible();
  await panel.getByLabel(/Language/).selectOption("zh-CN");
  await expect(panel.getByText("外观", { exact: true })).toBeVisible();
  await panel.getByLabel(/语言/).selectOption("en");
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
    .getByLabel("Space", { exact: true })
    .selectOption({ label: "Personal space" });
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
