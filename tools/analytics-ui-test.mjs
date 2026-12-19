// Isolated browser QA: real HTTP telemetry requests, no production data or user profile.
import { chromium } from "@playwright/test";
import { randomBytes } from "node:crypto";
import { mkdtempSync, mkdirSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import assert from "node:assert/strict";
import { createApp } from "../server/src/app.mjs";

const dir = mkdtempSync(join(tmpdir(), "foxtok-analytics-qa-"));
const password = randomBytes(32).toString("hex");
const origin = "http://127.0.0.1:18788";
const { server } = createApp({ dataDir: dir, trustedKeys: {}, adminPassword: password, origin });
await new Promise((r) => server.listen(18788, "127.0.0.1", r));
const browser = await chromium.launch({ headless: true });
const page = await browser.newPage({ viewport: { width: 1440, height: 900 }, locale: "ru-RU" });
const errors = [];
page.on("pageerror", (e) => errors.push(e.message));
const out = "artifacts/screenshots";
mkdirSync(out, { recursive: true });
try {
  await page.goto(origin);
  await page.getByLabel("Пароль администратора").fill(password);
  await page.getByRole("button", { name: "Войти в панель" }).click();
  await page.getByRole("heading", { name: "Обзор", exact: true }).waitFor();
  await page.locator(".chart-empty").waitFor();
  await page.screenshot({ path: `${out}/analytics-empty-desktop.png` });
  const id = randomBytes(16).toString("hex"), token = randomBytes(32).toString("hex");
  const payload = { consent: true, consentVersion: 2, id, token, engine: 5, core: 2023803030,
    android: 36, rules: "rules-1", channel: "stable", status: "healthy", foreground: true,
    usageDays: Array.from({ length: 7 }, (_, n) => ({
      day: new Date(Date.now() - n * 86400000).toISOString().slice(0, 10), totalMs: (n + 1) * 60000,
    })) };
  assert.equal((await fetch(origin + "/v1/telemetry", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(payload) })).status, 202);
  await page.getByRole("button", { name: "Обновить данные" }).click();
  await page.getByRole("heading", { name: "Распределение версий" }).waitFor();
  await page.getByRole("cell", { name: "100.0%", exact: true }).waitFor();
  await page.screenshot({ path: `${out}/analytics-desktop-1440.png`, fullPage: true });
  await page.getByLabel("Показатель графика").selectOption("usage");
  await page.getByRole("heading", { name: "Время использования", exact: true }).waitFor();
  await page.locator(".chart-point").first().focus();
  assert.match(await page.locator("#chart-tooltip").innerText(), /7 мин/);
  await page.screenshot({ path: `${out}/analytics-usage-desktop.png`, fullPage: true });
  await page.getByLabel("Канал", { exact: true }).selectOption("beta");
  await page.getByText("Версий пока нет", { exact: true }).waitFor();
  await page.getByLabel("Канал", { exact: true }).selectOption("all");
  await page.getByRole("cell", { name: "100.0%", exact: true }).waitFor();
  await page.setViewportSize({ width: 390, height: 844 });
  await page.getByRole("button", { name: "Обновить данные" }).click();
  await page.getByRole("cell", { name: "100.0%", exact: true }).waitFor();
  await page.screenshot({ path: `${out}/analytics-mobile-390.png`, fullPage: true });
  assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth), false);
  await page.getByLabel("Период", { exact: true }).selectOption("90");
  await page.waitForFunction(() => document.querySelectorAll(".chart-point").length === 90);
  await page.screenshot({ path: `${out}/analytics-90-days-mobile.png`, fullPage: true });
  assert.deepEqual(errors, []);
  console.log("Analytics browser QA passed: empty, activity, usage, tooltip, channel, 7/90 days, desktop/mobile.");
} catch (e) {
  await page.screenshot({ path: `${out}/analytics-qa-failure.png`, fullPage: true });
  console.error(await page.locator("body").innerText());
  throw e;
} finally {
  await browser.close();
  await new Promise((r) => server.close(r));
  rmSync(dir, { recursive: true, force: true });
}
