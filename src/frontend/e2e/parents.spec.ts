// req: S5-T13 / TEST-PLAN §7 — "director publishes → parent logs in on Android → sees the report book (Khmer digits) →
// downloads the PDF; another family's child is not visible" on the real stack. FR-RES-004/005, FR-PAR-002, BR-039,
// BR-051, API-RES-04/09, API-PAR-01..04, NFR-USE-03/05, NFR-USE-02 / QA C-2 (report book: axe WCAG 2.1 AA).
// Uses the synthetic data loaded by CI with --scores --parents (src/infra/testdata): school 00006 is a high school
// whose December test has scores for every class; its parents are syn.s00006.p0001 … No other E2E changes school 00006
// (accessibility.spec.ts only reads the parent home).
// Safe to run again: results already published are calculated again after the confirmation and published again.
import { expect, type Page, test } from "@playwright/test";
import kmFamily from "../src/messages/km/family.json";
import kmScores from "../src/messages/km/scores.json";
import { expectAccessible } from "./a11y";
import { env, login } from "./helpers";

const SCHOOL = "00006";
const TEST = "ប្រឡងប្រចាំខែធ្នូ"; // synthetic December test (scores.mjs)
const S = kmScores.scores;
const F = kmFamily.family;
const KHMER_NUMBER = /^[០-៩]+(\.[០-៩]+)?$/;

/** The children (student IDs) of the logged-in parent, as the app reads them. */
async function childIds(page: Page): Promise<string[]> {
  const res = await page.request.get("/api/v1/me/children");
  expect(res.status()).toBe(200);
  return ((await res.json()) as { studentId: string }[]).map((c) => c.studentId);
}

test("E2E 10: the director publishes; a parent on the phone reads the report book and downloads the PDF",
  async ({ page, context }, info) => {
    test.setTimeout(300_000);
    test.skip(info.project.name !== "android", "phone-first: runs in the android project");
    const password = env("E2E_SYNTH_PASSWORD");

    // 0. Another family's children, to check later that our parent cannot open them
    await login(page, `syn.s${SCHOOL}.p0002`, password);
    await expect(page).toHaveURL(/\/$/);
    const others = await childIds(page);
    await context.clearCookies();

    // 1. The director locks the December test, calculates and publishes the results of every class
    await login(page, `syn.s${SCHOOL}.director`, password);
    await expect(page).toHaveURL(/\/$/);
    await page.goto("/scores");
    const choice = page.getByRole("combobox", { name: S.school.period }).locator("visible=true");
    await choice.click();
    await page.getByRole("option", { name: TEST }).click();
    await expect(choice).toHaveText(TEST);
    const state = page.getByTestId("lock-state").locator("visible=true");
    await expect(state).toHaveText(new RegExp(`${S.lock.locked}|${S.lock.open}`));
    if ((await state.textContent())?.includes(S.lock.open)) {
      await page.getByRole("button", { name: S.lock.lock }).locator("visible=true").click();
      await page.getByRole("alertdialog").getByRole("button", { name: S.lock.lock }).click();
      await expect(state).toContainText(S.lock.locked);
    }
    await page.getByRole("button", { name: S.calc.start }).locator("visible=true").click();
    // a run before published them: calculating again needs the confirmation (they are withdrawn until published)
    const again = page.getByRole("alertdialog").getByRole("button", { name: S.calc.republishConfirm });
    const summary = page.getByTestId("calc-summary").locator("visible=true");
    await expect(again.or(summary)).toBeVisible({ timeout: 90_000 });
    if (await again.isVisible()) await again.click();
    await expect(summary).toBeVisible({ timeout: 90_000 });

    await page.getByRole("button", { name: S.publish.start, exact: true }).locator("visible=true").click();
    await page.getByRole("alertdialog").getByRole("button", { name: S.publish.start }).click();
    const published = page.getByTestId("publish-summary").locator("visible=true");
    await expect(published).toBeVisible({ timeout: 60_000 });
    console.log(await published.textContent());

    // 2. The parent, on the phone: my children → latest result in Khmer digits → report book
    await context.clearCookies();
    await login(page, `syn.s${SCHOOL}.p0001`, password);
    await expect(page).toHaveURL(/\/$/);
    const mine = await childIds(page);
    expect(mine.length).toBeGreaterThan(0);
    await page.goto("/my-children");
    const latest = page.getByTestId("latest-result").locator("visible=true");
    await expect(latest).toBeVisible();
    await expect(latest).toContainText(TEST);
    await expect(latest).toContainText(/[០-៩]+ ក្នុងចំណោម [០-៩]+/);
    await latest.getByRole("link", { name: F.openBook }).click();
    await expect(page).toHaveURL(/\/family\/\d+\/report-book\?/);
    await expect(page.getByRole("heading", { name: new RegExp(S.book.title) }).locator("visible=true")).toBeVisible();
    await expect(page.getByTestId("book-total").locator("visible=true")).toHaveText(KHMER_NUMBER);
    await expect(page.getByTestId("book-publication")).toHaveCount(0);   // families never see the publication time
    // QA C-2: the report book on the phone meets WCAG 2.1 AA (freshly loaded: no hidden copies of earlier pages)
    await page.reload();
    await expect(page.getByTestId("book-total").locator("visible=true")).toHaveText(KHMER_NUMBER);
    await expectAccessible(page, "report book (parent)");

    // 3. The PDF: made by a job the first time, then downloaded
    const download = page.waitForEvent("download", { timeout: 120_000 });
    await page.getByRole("button", { name: S.book.pdf, exact: true }).locator("visible=true").click();
    const file = await download;
    expect(file.suggestedFilename()).toMatch(/\.pdf$/);
    const path = await file.path();
    const { readFileSync } = await import("node:fs");
    expect(readFileSync(path).subarray(0, 5).toString()).toBe("%PDF-");

    // 4. Another family's child is not visible to this parent: not listed, and 404 when asked for directly
    const strangers = others.filter((id) => !mine.includes(id));
    expect(strangers.length).toBeGreaterThan(0);
    for (const id of strangers) {
      expect((await page.request.get(`/api/v1/me/children/${id}/summary`)).status()).toBe(404);
      expect((await page.request.get(`/api/v1/students/${id}/results?academicYearId=1`)).status()).toBe(404);
    }
    await page.goto(`/my-children?child=${strangers[0]}`);
    await expect(page.getByTestId("child-class").locator("visible=true")).toBeVisible();
    // the address names a stranger, but the screen shows the parent's own (first) child
    await expect(page.locator('[aria-pressed="true"]:visible')).toHaveCount(mine.length > 1 ? 1 : 0);
  });
