// req: NFR-USE-02, TEST-PLAN §1.1 (accessibility), QA C-2 — automated WCAG 2.1 AA checks (axe-core) of the main
// screens, on desktop Chrome and Android emulation. Fails on serious / critical violations (see a11y.ts).
// Reads only: it uses the synthetic accounts loaded by CI (src/infra/testdata) that the other E2E use, and never saves.
//   login page            — no session
//   home (dashboard), class list, reports — director of school 00002 (as E2E 16)
//   reports of a district — district officer d0190 (as E2E 16)
//   attendance sheet      — teacher t002 of school 00008, class 8A (as E2E 7)
//   score sheet           — teacher t001 of school 00003, class 7A, semester 1 exam, maths (as E2E 8)
//   parent home           — parent p0001 of school 00006 (as E2E 10)
// The report book a parent opens is checked in parents.spec.ts (E2E 10), the only place where it is surely published.
// Every check runs on a freshly loaded page (goto / reload): Next.js keeps recently left pages alive but hidden, and
// those hidden copies would only add noise to the report.
import { expect, test, type Page } from "@playwright/test";
import kmClasses from "../src/messages/km/classes.json";
import kmReports from "../src/messages/km/reports.json";
import { expectAccessible } from "./a11y";
import { env, login } from "./helpers";

const R = kmReports.reports;
const before = (text: string) => text.split("{")[0].trim();
const EXAM = "ប្រឡងឆមាសទី១"; // synthetic semester 1 exam (scores.mjs), as in scores.spec.ts
const SUBJECT = "គណិតវិទ្យា"; // synthetic maths

/** Today in Cambodia (the school's day), as YYYY-MM-DD. */
const cambodiaToday = () =>
  new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Phnom_Penh", year: "numeric", month: "2-digit", day: "2-digit" })
    .format(new Date());

/** The latest school day (Monday–Saturday) not after today, as in attendance.spec.ts. */
function latestSchoolDay(today: string): string {
  const d = new Date(`${today}T00:00:00Z`);
  if (d.getUTCDay() === 0) d.setUTCDate(d.getUTCDate() - 1);
  return d.toISOString().slice(0, 10);
}

/** Logs in with a synthetic account and waits for the home page. */
async function loginAs(page: Page, username: string) {
  await login(page, username, env("E2E_SYNTH_PASSWORD"));
  await expect(page).toHaveURL(/\/$/);
}

test.describe("accessibility: WCAG 2.1 AA (axe-core)", () => {
  test("login page", async ({ page }) => {
    await page.goto("/login");
    await expect(page.locator("#username:visible")).toBeVisible();
    await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
    await expectAccessible(page, "login");
  });

  test("director: home with the school dashboard, class list and reports", async ({ page }) => {
    await loginAs(page, "syn.s00002.director");

    await page.goto("/");
    await expect(page.getByText(R.today.title, { exact: true }).locator("visible=true")).toBeVisible();
    await expect(page.getByText(new RegExp(`^${before(R.dataAsOf)}`)).locator("visible=true").first()).toBeVisible();
    await expectAccessible(page, "home (school dashboard)");

    await page.goto("/classes");
    await expect(page.getByRole("heading", { level: 1, name: kmClasses.classes.title })).toBeVisible();
    await expect(page.getByRole("table").locator("visible=true").first()).toBeVisible();
    await expectAccessible(page, "class list");

    await page.goto("/reports");
    await expect(page.getByRole("heading", { name: R.levels.SCHOOL, exact: true }).locator("visible=true")).toBeVisible();
    await expectAccessible(page, "reports (school)");
  });

  test("district officer: reports of the district", async ({ page }) => {
    await loginAs(page, "syn.d0190.officer");
    await page.goto("/reports");
    await expect(page.getByRole("heading", { name: R.levels.DISTRICT, exact: true }).locator("visible=true"))
      .toBeVisible();
    await expect(page.getByText(new RegExp(`^${before(R.dataAsOf)}`)).locator("visible=true").first()).toBeVisible();
    await expectAccessible(page, "reports (district)");
  });

  test("teacher: attendance sheet", async ({ page }) => {
    await loginAs(page, "syn.s00008.t002");
    await page.goto("/attendance/today");
    const card = page.locator("li:visible").filter({ hasText: "8A" }).first();
    await expect(card).toBeVisible();
    await expectAccessible(page, "attendance today");

    const href = await card.getByRole("link").getAttribute("href");
    expect(href).toMatch(/^\/attendance\/classes\/\d+/);
    const sheet = `${href!.split("?")[0]}?date=${latestSchoolDay(cambodiaToday())}`;
    await page.goto(sheet);
    await expect(page.locator("ol li:visible").first()).toBeVisible();
    await expectAccessible(page, "attendance sheet");
  });

  test("teacher: score sheet", async ({ page }) => {
    await loginAs(page, "syn.s00003.t001");
    await page.goto("/scores");
    await page.locator("li:visible").filter({ hasText: "7A" }).first().getByRole("link").click();
    await expect(page).toHaveURL(/\/scores\/classes\/\d+$/);
    await page.getByRole("link", { name: new RegExp(EXAM) }).locator("visible=true").first().click();
    await expect(page).toHaveURL(/\/scores\/classes\/\d+\?period=\d+$/);
    await page.locator("li:visible").filter({ hasText: SUBJECT }).first().getByRole("link").click();
    await expect(page).toHaveURL(/\/scores\/classes\/\d+\/sheet\?period=\d+&subject=\d+$/);

    await page.reload();
    await expect(page.locator("ol li:visible").first()).toBeVisible();
    await expect(page.getByTestId("sheet-progress").locator("visible=true")).toBeVisible();
    await expectAccessible(page, "score sheet");
  });

  test("parent: home of my children", async ({ page }) => {
    await loginAs(page, "syn.s00006.p0001");
    await page.goto("/my-children");
    await expect(page.getByTestId("child-class").locator("visible=true")).toBeVisible();
    await expectAccessible(page, "parent home");
  });
});
