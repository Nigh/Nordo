import { test, expect, type Locator } from "@playwright/test";
import { readFileSync } from "node:fs";
import { randomUUID } from "node:crypto";

async function point(handle: Locator, fraction = 0.5) {
  await handle.scrollIntoViewIfNeeded();
  const box = (await handle.boundingBox())!;
  return { x: box.x + box.width / 2, y: box.y + box.height * fraction };
}

async function drag(from: Locator, to: Locator, cancel = false) {
  const page = from.page();
  const start = await point(from);
  const end = await point(to);
  end.y += end.y > start.y ? 10 : -10;
  await page.mouse.move(start.x, start.y);
  await page.mouse.down();
  await page.mouse.move(end.x, end.y, { steps: 6 });
  if (cancel) await page.keyboard.press("Escape");
  await page.mouse.up();
}

test("setup, persist, reload offline, reconnect and logout", async ({
  page,
  context,
  browserName,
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
  const main = page.locator("main");
  const nav = page.locator("nav");
  const detail = page.locator("aside");
  const handles = main.locator("button.grip");
  const titles = main.locator(".task .name > span");
  const review = "Review the release notes";
  const book = "Book train tickets";
  const coffee = "Pick up coffee beans";
  await expect(titles).toHaveText([review, book, coffee]);
  await expect(handles.first()).toHaveAccessibleName(/Reorder .*Review/);
  await drag(handles.first(), handles.last());
  await expect(titles).toHaveText([book, coffee, review]);
  await page.reload();
  await expect(titles).toHaveText([book, coffee, review]);
  await nav.getByText("All Tasks", { exact: true }).click();
  await expect(titles).toHaveText([review, book, coffee]);
  await nav.getByText("My Day", { exact: true }).click();
  await expect(titles).toHaveText([book, coffee, review]);
  await drag(handles.first(), handles.last(), true);
  await expect(titles).toHaveText([book, coffee, review]);
  if (browserName === "chromium") {
    const session = await context.newCDPSession(page);
    const start = await point(handles.last());
    const end = await point(handles.first(), 0.2);
    await session.send("Input.dispatchTouchEvent", { type: "touchStart", touchPoints: [start] });
    await session.send("Input.dispatchTouchEvent", { type: "touchMove", touchPoints: [end] });
    await session.send("Input.dispatchTouchEvent", { type: "touchEnd", touchPoints: [] });
    await session.detach();
  } else {
    await handles.last().click();
    await handles.first().click();
  }
  await expect(titles).toHaveText([review, book, coffee]);
  const reviewHandle = main.getByRole("button", { name: /Reorder .*Review/ });
  await reviewHandle.press("Space");
  await page.keyboard.press("ArrowDown");
  await page.keyboard.press("Enter");
  await expect(titles).toHaveText([book, review, coffee]);
  await expect(reviewHandle).toBeFocused();
  await reviewHandle.click();
  await handles.first().click();
  await expect(titles).toHaveText([review, book, coffee]);
  const select = main.getByRole("checkbox", { name: book, exact: true });
  await select.check();
  await expect(main.locator(".actions").getByText("Delete")).toBeVisible();
  await select.uncheck();
  await page.getByText(book, { exact: true }).click();
  await expect(detail).toBeVisible();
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
  await expect(titles).toHaveText([book, review, coffee]);
  await drag(handles.last(), main.locator(".task").first().getByText(book));
  await expect(titles).toHaveText([book, review, coffee]);
  await page.getByText(book, { exact: true }).click();
  const child = detail.getByPlaceholder(/Subtasks/);
  const longStep = "Check the departure platform and confirm the connection ".repeat(2).trim();
  for (const title of ["Find seats", longStep]) {
    await child.fill(title);
    await child.press("Enter");
  }
  await detail.getByLabel("Tags Find seats").click();
  await detail.getByPlaceholder("Find or create a tag").fill("Rail");
  await detail.getByPlaceholder("Find or create a tag").press("Enter");
  await expect(detail.getByText("#Rail")).toHaveAttribute(
    "aria-pressed",
    "true",
  );
  await detail.getByText("Save", { exact: true }).click();
  const steps = detail.locator(".step button.grip");
  const save = detail.getByText("Save", { exact: true });
  await main.getByText(book, { exact: true }).click();
  await expect(detail.getByRole("button", { name: /^Move (up|down)$/ })).toHaveCount(0);
  await expect(steps.first()).toHaveAccessibleName(/Reorder .*Find seats/);
  await drag(steps.first(), steps.last());
  await expect(steps.first()).toHaveAccessibleName(/Check the departure/);
  await detail.getByLabel("Close", { exact: true }).click();
  await main.getByText(book, { exact: true }).click();
  await expect(steps.first()).toHaveAccessibleName(/Find seats/);
  for (const width of [360, 768, 1440]) {
    await page.setViewportSize({ width, height: 900 });
    await steps.first().focus();
    await expect(steps.first()).toBeFocused();
    await expect(steps.first()).toBeInViewport();
    expect(await detail.evaluate((el) => el.scrollWidth <= el.clientWidth)).toBe(true);
  }
  await drag(steps.first(), steps.last());
  await save.click();
  await main.getByText(book, { exact: true }).click();
  await expect(steps.first()).toHaveAccessibleName(/Check the departure/);
  await expect(detail.locator(".step").last().getByLabel("Tags Find seats")).toBeVisible();
  await detail.getByLabel("Close", { exact: true }).click();

  for (const tag of ["Car", "Bus"]) {
    await nav.getByText("New tag", { exact: true }).click();
    await detail.locator(".title").fill(tag);
    await detail.getByPlaceholder("Group", { exact: true }).fill("Transport");
    await save.click();
    await expect(nav.getByRole("button", { name: "# " + tag, exact: true })).toBeVisible();
  }
  const tagHandles = nav.locator("button.grip");
  await expect(tagHandles).toHaveCount(4);
  await drag(tagHandles.first(), tagHandles.last());
  await expect(tagHandles.first()).toHaveAccessibleName(/Travel/);
  await drag(tagHandles.first(), tagHandles.nth(1));
  await expect(tagHandles.first()).toHaveAccessibleName(/Rail/);
  await expect(page.getByText("Synced")).toBeVisible();
  await page.reload();
  await expect(tagHandles.first()).toHaveAccessibleName(/Rail/);
  await expect(tagHandles.nth(1)).toHaveAccessibleName(/Travel/);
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
  for (const [title, date] of [[review, "2090-01-02"], [book, "2090-01-03"]]) {
    await main.getByText(title, { exact: true }).click();
    await detail.getByLabel("Due date").fill(date);
    await save.click();
    await expect(main.locator(".task").filter({ hasText: title })).toContainText(date);
  }
  await expect(titles).toHaveText([review, book, coffee]);
  await drag(handles.first(), main.getByText(coffee, { exact: true }));
  await expect(titles).toHaveText([review, book, coffee]);
  await drag(handles.first(), handles.nth(1));
  await expect(titles).toHaveText([book, review, coffee]);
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
  await expect(page.locator("main").getByText("Pick up coffee beans")).toHaveCount(0);
  await expect(page.locator("nav").getByText(/Spaces|New space/)).toHaveCount(0);
  const dates = await page.evaluate(() =>
    [3, 2, 1, 0].map((days) => {
      const date = new Date();
      date.setDate(date.getDate() - days);
      return date.toLocaleDateString("sv-SE");
    }),
  );
  await add.fill("Daily walk");
  await add.press("Enter");
  await page.getByText("Daily walk", { exact: true }).click();
  await detail.getByLabel("Due date").fill(dates[0]);
  await detail.locator("label select").first().selectOption("daily");
  await detail.getByLabel("Reminder", { exact: true }).fill("23:58");
  await expect(page.getByText("Synced")).toBeVisible();
  await context.setOffline(true);
  await detail.getByText("Save", { exact: true }).click();
  const walk = page.locator(".task").filter({ hasText: "Daily walk" });
  await expect(walk).toHaveCount(1);
  await expect(walk).toContainText(dates[3]);
  await page.locator("nav").getByText("Overdue", { exact: true }).click();
  const series = page.locator(".history").filter({ hasText: "Daily walk" });
  await expect(series).toHaveCount(1);
  await series.locator("summary").click();
  await expect(series.getByRole("checkbox")).toHaveCount(3);
  const instances = series.locator(":scope > .child");
  await expect(instances).toContainText([dates[2], dates[1], dates[0]]);
  await expect(series.locator("button.grip")).toHaveCount(0);
  await series.getByLabel("Complete Daily walk " + dates[1]).check();
  await expect(series.getByRole("checkbox")).toHaveCount(2);
  await expect(series).toContainText(dates[0]);
  await expect(series).toContainText(dates[2]);
  await expect(series).not.toContainText(dates[1]);
  await series.getByLabel("Complete Daily walk " + dates[0]).check();
  await expect(instances).toHaveCount(1);
  await expect(instances.first()).toContainText(dates[2]);
  await page.locator("nav").getByText("Completed", { exact: true }).click();
  await series.locator("summary").click();
  await expect(instances).toContainText([dates[0], dates[1]]);
  await expect(handles).toHaveCount(0);
  await expect(series).toContainText("Scheduled for · " + dates[1]);
  await expect(series).toContainText("Completed on · " + dates[3]);
  await page.reload();
  await expect(walk).toContainText(dates[3]);
  await context.setOffline(false);
  await expect.poll(async () => {
    const snapshot = await (await context.request.get("/api/v1/sync/snapshot")).json();
    return snapshot.changes
      .filter((t: { title: string }) => t.title === "Daily walk")
      .map((t: { dueDate: string; completed: boolean }) => [t.dueDate, !!t.completed])
      .sort();
  }).toEqual(dates.map((date, i) => [date, i < 2]));
  await page.locator("nav").getByText("My Day", { exact: true }).click();
  await page.setViewportSize({ width: 390, height: 844 });
  if (!process.env.BROWSER)
    await page.screenshot({ path: "../docs/screenshots/mobile.png" });
  await context.setOffline(true);
  await page.reload();
  await expect(page.getByText("Book train tickets")).toBeVisible();
  const offlineTitle = `Offline addition: ${"很长的任务标题".repeat(12)}`;
  await add.fill(offlineTitle);
  await add.press("Enter");
  await expect(page.getByText(offlineTitle, { exact: true })).toBeVisible();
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
  await panel.getByRole("switch").click();
  await panel.locator(".close").click();
  await page.setViewportSize({ width: 360, height: 844 });
  const mobileHandle = main.getByRole("button", { name: /^调整顺序 .*Offline addition/ });
  await mobileHandle.focus();
  await expect(mobileHandle).toBeInViewport();
  await expect(mobileHandle).toBeFocused();
  const mobileBox = (await mobileHandle.boundingBox())!;
  expect(Math.min(mobileBox.width, mobileBox.height)).toBeGreaterThanOrEqual(44);
  expect(await main.evaluate((el) => el.scrollWidth <= el.clientWidth)).toBe(true);
  await page.getByRole("button", { name: "导航" }).click();
  await nav.getByText("Alex").click();
  await panel.getByRole("switch").click();
  await page.setViewportSize({ width: 390, height: 844 });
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
    .getByLabel("Destination", { exact: true })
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
