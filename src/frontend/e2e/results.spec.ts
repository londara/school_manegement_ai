// req: S4-T11 / TEST-PLAN §7 — "teacher enters scores (Android) → director sees complete → locks → calculates →
// ranking list shows ties" on the real stack. FR-SCO-001/004/005, FR-RES-001/003, BR-034/036, API-SCO-03b.
// Uses the synthetic data loaded by CI with --scores (src/infra/testdata): school 00004 is a primary school (grades
// 1–6, one class per grade, max score 10); teacher t001 is homeroom of 1A, whose December test already has scores for
// every subject. No other E2E uses school 00004. Safe to run again: a locked test is unlocked first (with a reason).
import { expect, type Page, test } from "@playwright/test";
import kmScores from "../src/messages/km/scores.json";
import { env, login } from "./helpers";

const SCHOOL = "00004";
const CLASS = "1A";
const TEST = "ប្រឡងប្រចាំខែធ្នូ"; // synthetic December test (scores.mjs)
const S = kmScores.scores;

/** The director's school screen with the December test chosen. */
async function schoolScreen(page: Page) {
  await page.goto("/scores");
  const choice = page.getByRole("combobox", { name: S.school.period }).locator("visible=true");
  await choice.click();
  await page.getByRole("option", { name: TEST }).click();
  await expect(choice).toHaveText(TEST);   // the first open test is chosen already, so the URL may not change
}

test("E2E 9: complete → lock → calculate → ranking with a tie", async ({ page, context }, info) => {
  test.setTimeout(300_000);
  test.skip(info.project.name !== "android", "phone-first: runs in the android project");
  const password = env("E2E_SYNTH_PASSWORD");

  // 0. A run before may have left the test locked: the director opens it again (reason required, audited)
  await login(page, `syn.s${SCHOOL}.director`, password);
  await expect(page).toHaveURL(/\/$/);
  await schoolScreen(page);
  const state = page.getByTestId("lock-state").locator("visible=true");
  await expect(state).toHaveText(new RegExp(`${S.lock.locked}|${S.lock.open}`));   // loaded before deciding
  if ((await state.textContent())?.includes(S.lock.locked)) {
    await page.getByRole("button", { name: S.lock.unlock }).locator("visible=true").click();
    await page.getByLabel(S.lock.reason).fill("E2E 9 runs again");
    await page.getByRole("dialog").getByRole("button", { name: S.lock.unlock }).click();
    await expect(page.getByText(S.lock.unlocked)).toBeVisible();
  }

  // 1. The homeroom teacher gives the first two students of 1A the same score in every subject (a tie)
  await context.clearCookies();
  await login(page, `syn.s${SCHOOL}.t001`, password);
  await expect(page).toHaveURL(/\/$/);
  await page.goto("/scores");
  await page.locator("li:visible").filter({ hasText: CLASS }).first().getByRole("link").click();
  await page.getByRole("link", { name: new RegExp(TEST) }).locator("visible=true").first().click();
  await expect(page).toHaveURL(/\/scores\/classes\/\d+\?period=\d+$/);
  const classPage = page.url();
  const subjects = page.locator("li:visible").filter({ has: page.getByRole("link") });
  await expect(subjects.first()).toBeVisible();
  const subjectCount = await subjects.count();

  const names: string[] = [];
  for (let s = 0; s < subjectCount; s++) {
    await page.goto(classPage);
    await subjects.nth(s).getByRole("link").click();
    await expect(page).toHaveURL(/\/sheet\?period=\d+&subject=\d+$/);
    const students = page.locator("ol li:visible");
    await expect(students.nth(1)).toBeVisible();
    for (let i = 0; i < 2; i++) {
      // the synthetic data marks about 5 % absent: they get a score here
      const toggle = students.nth(i).getByRole("button", { name: new RegExp(S.sheet.absent) });
      if ((await toggle.getAttribute("aria-pressed")) === "true") await toggle.click();
      await students.nth(i).getByRole("textbox").fill("9");
      if (s === 0) names.push((await students.nth(i).locator("span.font-medium").textContent())!.trim());
    }
    // nothing to save when a run before already gave them these scores
    const save = page.getByRole("button", {
      name: new RegExp(`^(${S.sheet.save}|${S.sheet.saveAgain}|${S.sheet.upToDate})$`),
    });
    if (await save.isEnabled()) {
      await save.click();
      await expect(page.getByText(S.sheet.saved)).toBeVisible();
    }
    await expect(page.getByRole("button", { name: S.sheet.upToDate })).toBeDisabled();
  }
  console.log(`tie between ${names.join(" and ")} in ${subjectCount} subjects`);

  // 2. The director sees 1A complete, locks the test and calculates its results
  await context.clearCookies();
  await login(page, `syn.s${SCHOOL}.director`, password);
  await expect(page).toHaveURL(/\/$/);
  await schoolScreen(page);
  const card = page.locator("li:visible").filter({ hasText: CLASS }).first();
  await expect(card).toContainText(S.school.complete);
  await page.getByRole("button", { name: S.lock.lock }).locator("visible=true").click();
  await page.getByRole("alertdialog").getByRole("button", { name: S.lock.lock }).click();
  await expect(page.getByText(S.lock.lockedDone)).toBeVisible();
  await expect(state).toContainText(S.lock.locked);

  await page.getByRole("button", { name: S.calc.start }).locator("visible=true").click();
  await expect(page.getByTestId("calc-summary").locator("visible=true")).toBeVisible({ timeout: 90_000 });

  // 3. The ranking list of 1A: the two students share a rank ("2 / 5", "2 / 5" — Khmer digits)
  await card.getByRole("link", { name: S.school.ranking }).click();
  await expect(page).toHaveURL(/\/scores\/classes\/\d+\/ranking\?/);
  const rankOf = (name: string) =>
    page.getByRole("row").filter({ hasText: name }).locator("visible=true").first().getByRole("cell").first();
  await expect(rankOf(names[0])).toHaveText(/^[០-៩]+ \/ [០-៩]+$/);
  expect(await rankOf(names[0]).textContent()).toBe(await rankOf(names[1]).textContent());
});
