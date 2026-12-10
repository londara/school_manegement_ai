// req: S7-T14 / TEST-PLAN §7 — E2E 16 "director dashboard; district officer opens the enrollment report" on the real
// stack, phone and desktop (FR-RPT-001..005, API-RPT-01..05, NFR-USE-03). Export (S7-T08): the officer exports the
// school's enrollment report to Excel and downloads it. Reads only (the export file is the officer's own): both projects.
// Uses the synthetic data loaded by CI with --summary: every synthetic school has summary rows ("data as of").
import { expect, type Page, test } from "@playwright/test";
import kmReports from "../src/messages/km/reports.json";
import { env, login, MSG, openMenu } from "./helpers";

const R = kmReports.reports;
const before = (text: string) => text.split("{")[0].trim();

async function getJson<T>(page: Page, path: string): Promise<T> {
  const res = await page.request.get(path);
  expect(res.status(), path).toBe(200);
  return (await res.json()) as T;
}

test("E2E 16: the director's home shows the school dashboard with today and \"data as of\"", async ({ page }) => {
  await login(page, "syn.s00002.director", env("E2E_SYNTH_PASSWORD"));
  await expect(page).toHaveURL(/\/$/);
  await expect(page.getByText(R.today.title, { exact: true }).locator("visible=true")).toBeVisible();
  await expect(page.getByText(new RegExp(`^${before(R.dataAsOf)} [០-៩]{2}/[០-៩]{2}/[០-៩]{4}`)).locator("visible=true"))
    .toBeVisible();
  await expect(page.getByText(R.measures.students, { exact: true }).locator("visible=true").first()).toBeVisible();
  // the menu leads to the reports of the school
  await openMenu(page, "km");
  await page.getByRole("link", { name: MSG.km.nav.reports }).locator("visible=true").first().click();
  await expect(page).toHaveURL(/\/reports$/);
  await expect(page.getByRole("heading", { name: R.levels.SCHOOL, exact: true }).locator("visible=true")).toBeVisible();
});

test("E2E 16: a district officer opens a school of the district and its enrollment report", async ({ page }) => {
  await login(page, "syn.d0190.officer", env("E2E_SYNTH_PASSWORD"));
  await expect(page).toHaveURL(/\/$/);
  const me = await getJson<{ roles: { scopeType: string; scopeId: string }[] }>(page, "/api/v1/me");
  const district = me.roles.find((r) => r.scopeType === "DISTRICT")!.scopeId;
  const dashboard = await getJson<{ rows: { nameKh: string }[] }>(page, `/api/v1/districts/${district}/dashboard`);
  expect(dashboard.rows.length).toBeGreaterThan(0);
  const schoolName = dashboard.rows[0].nameKh;

  await page.goto("/reports");
  await expect(page.getByRole("heading", { name: R.levels.DISTRICT, exact: true }).locator("visible=true")).toBeVisible();
  await expect(page.getByText(new RegExp(`^${before(R.dataAsOf)}`)).locator("visible=true")).toBeVisible();
  await page.getByRole("button", { name: schoolName }).locator("visible=true").click();
  await expect(page.getByRole("heading", { name: schoolName, exact: true }).locator("visible=true")).toBeVisible();
  await expect(page.getByText(R.today.title, { exact: true }).locator("visible=true")).toBeVisible();

  await page.getByRole("tab", { name: R.tabs.enrollment }).locator("visible=true").click();
  // opens the school's counts by grade (waits for the report list, not the heading of the same name)
  await page.locator("details > summary").filter({ hasText: schoolName }).locator("visible=true").click();
  await expect(page.getByRole("row", { name: new RegExp(`^${R.total}`) }).locator("visible=true")).toBeVisible();

  // S7-T08: the report goes to Excel through a background job, then downloads (plain layout until EXT-010)
  await expect(page.getByText(R.export.plainLayout).locator("visible=true")).toBeVisible();
  const fill = (text: string) => text.replace("{format}", "Excel");
  await page.getByRole("button", { name: fill(R.export.start) }).locator("visible=true").click();
  const download = page.waitForEvent("download", { timeout: 60_000 });
  await page.getByRole("button", { name: fill(R.export.download) }).locator("visible=true").click({ timeout: 60_000 });
  const file = await download;
  expect(file.suggestedFilename()).toMatch(/^enrollment-school-.*\.xlsx$/);
  const { readFileSync } = await import("node:fs");
  expect(readFileSync(await file.path()).subarray(0, 2).toString()).toBe("PK");   // an xlsx is a zip

  await page.getByRole("button", { name: before(R.up) }).locator("visible=true").click();
  await expect(page.getByRole("heading", { name: R.levels.DISTRICT, exact: true }).locator("visible=true")).toBeVisible();
});
