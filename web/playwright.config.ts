import { defineConfig } from "@playwright/test";
import { mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
const dir = process.env.TEST_DIR || mkdtempSync(join(tmpdir(), "nordo-test-"));
process.env.TEST_DIR = dir;
export default defineConfig({
  testDir: "tests",
  workers: 1,
  timeout: 45000,
  use: {
    browserName: (process.env.BROWSER || "chromium") as
      "chromium" | "firefox" | "webkit",
    baseURL: "http://127.0.0.1:19831",
    locale: "en-US",
    launchOptions: { executablePath: process.env.CHROME },
  },
  webServer: {
    command:
      "../dist/nordo-linux-amd64 --host 127.0.0.1 --port 19831 --data-dir " +
      dir,
    url: "http://127.0.0.1:19831/readyz",
  },
});
