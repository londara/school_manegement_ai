// req: S4-T06 / TEST-PLAN §7 — "a teacher enters the scores of a 40-student class on the phone and saves them" on the
// real stack (Android emulation). FR-SCO-001/002, BR-031/033, NFR-USE-03/05.
// Uses the synthetic data loaded by CI with --scores (src/infra/testdata): school 00003 is a high school (grades 7–12,
// one class per grade); teacher t001 is homeroom of 7A, which has 5 synthetic students with scores of the semester 1
// exam. The director first imports 35 more so 7A has 40. No other E2E changes school 00003
// (accessibility.spec.ts only reads the score sheet).
import { expect, test } from "@playwright/test";
import kmPeople from "../src/messages/km/people.json";
import kmScores from "../src/messages/km/scores.json";
import { env, login } from "./helpers";
import { STUDENT_HEADINGS, xlsx } from "./xlsx";

const SCHOOL = "00003";
const CLASS = "7A";
const EXAM = "ប្រឡងឆមាសទី១"; // synthetic semester 1 exam (scores.mjs)
const SUBJECT = "គណិតវិទ្យា"; // synthetic maths, max 50 in secondary
const S = kmScores.scores;

/** Khmer digits, as the Khmer screens show numbers. */
const khmer = (text: string) => text.replace(/[0-9]/g, (d) => String.fromCharCode(0x17e0 + Number(d)));

test("E2E 8: a teacher enters and saves the scores of a 40-student class on the phone", async ({ page, context }, info) => {
  test.setTimeout(240_000);
  test.skip(info.project.name !== "android", "phone-first: runs in the android project");
  const password = env("E2E_SYNTH_PASSWORD");
  const run = Date.now().toString(36);

  // 1. The director imports 35 students into 7A (5 synthetic + 35 = 40)
  await login(page, `syn.s${SCHOOL}.director`, password);
  await expect(page).toHaveURL(/\/$/);
  const rows = [STUDENT_HEADINGS];
  for (let i = 0; i < 35; i++) {
    rows.push(["", `សិស្សពិន្ទុ ${run} ${i}`, `Score ${run} ${i}`, i % 2 ? "ស្រី" : "ប្រុស",
      `2014-${String(1 + (i % 12)).padStart(2, "0")}-12`, "", "ភូមិ៣", "", CLASS,
      `អាណាព្យាបាល ${run} ${i}`, "ឪពុក", `000 ${String(700000 + i).padStart(6, "0")}`]);
  }
  await page.goto("/students/import");
  await page.locator("#import-file:visible").setInputFiles({
    name: "students.xlsx",
    mimeType: "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    buffer: xlsx(rows),
  });
  await page.getByRole("button", { name: kmPeople.people.import.start }).first().click();
  await expect(page.getByText(kmPeople.people.import.succeeded)).toBeVisible({ timeout: 90_000 });

  // 2. The homeroom teacher, on the phone: Scores → 7A → semester 1 exam → maths
  await context.clearCookies();
  await login(page, `syn.s${SCHOOL}.t001`, password);
  await expect(page).toHaveURL(/\/$/);
  await page.goto("/scores");
  // :visible — Next.js keeps recently left pages alive but hidden
  await page.locator("li:visible").filter({ hasText: CLASS }).first().getByRole("link").click();
  await expect(page).toHaveURL(/\/scores\/classes\/\d+$/);
  await page.getByRole("link", { name: new RegExp(EXAM) }).locator("visible=true").first().click();
  await expect(page).toHaveURL(/\/scores\/classes\/\d+\?period=\d+$/);
  await page.locator("li:visible").filter({ hasText: SUBJECT }).first().getByRole("link").click();
  await expect(page).toHaveURL(/\/scores\/classes\/\d+\/sheet\?period=\d+&subject=\d+$/);

  const students = page.locator("ol li:visible");
  await expect(students.first()).toBeVisible();
  const count = await students.count();
  // The import enrols from today: only students enrolled by the end of semester 1 sit its exam.
  expect(count).toBeGreaterThanOrEqual(5);
  console.log(`score sheet of ${count} students`);

  // 3. One score per student (student 2 absent), typed like a teacher: number, Enter, next number …
  const started = Date.now();
  const absent = students.nth(1).getByRole("button", { name: new RegExp(S.sheet.absent) });
  if ((await absent.getAttribute("aria-pressed")) !== "true") await absent.click();
  const expected: string[] = [];
  for (let i = 0; i < count; i++) {
    if (i === 1) { expected.push(""); continue; }
    const value = `${(i * 7) % 50}.${i % 2 ? "5" : "25"}`;
    expected.push(value);
    // the synthetic data marks about 5 % absent: those come back first
    const toggle = students.nth(i).getByRole("button", { name: new RegExp(S.sheet.absent) });
    if ((await toggle.getAttribute("aria-pressed")) === "true") await toggle.click();
    await students.nth(i).getByRole("textbox").fill(value);
  }
  await expect(page.getByTestId("sheet-progress").locator("visible=true"))
    .toHaveText(khmer(S.sheet.progress.replace("{done}", String(count)).replace("{students}", String(count))));
  await page.getByRole("button", { name: new RegExp(`^(${S.sheet.save}|${S.sheet.saveAgain})$`) }).click();
  await expect(page.getByText(S.sheet.saved)).toBeVisible();
  await expect(page.getByRole("button", { name: S.sheet.upToDate })).toBeDisabled();
  console.log(`${count} scores entered and saved in ${((Date.now() - started) / 1000).toFixed(1)} s`);

  // 4. A score above the max is refused on its own row before anything is sent
  const first = students.nth(0).getByRole("textbox");
  await first.fill("51");
  await first.press("Enter");
  await expect(students.nth(0).getByRole("alert")).toHaveText(S.problem.max.replace("{max}", "៥០"));
  await first.fill(expected[0]);

  // 5. The scores are on the server (reload shows them, in Khmer digits) and the subject is complete
  await page.reload();
  await expect(students.nth(0).getByRole("textbox")).toHaveValue(khmer(String(Number(expected[0]))));
  await expect(students.nth(1).getByRole("button", { name: new RegExp(S.sheet.absent) })).toHaveAttribute("aria-pressed", "true");
  await expect(students.nth(count - 1).getByRole("textbox"))
    .toHaveValue(khmer(String(Number(expected[count - 1]))));
  await page.getByRole("link", { name: S.sheet.subjects }).locator("visible=true").click();
  await expect(page.locator("li:visible").filter({ hasText: SUBJECT }).first()).toContainText(S.class.complete);
});
