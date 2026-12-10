// req: S3-T08, S3-T13 / TEST-PLAN §7 — "a teacher takes attendance of a 40-student class on the phone in under a minute"
// on the real stack (Android emulation). FR-ATT-001..003, FR-ATT-005, NFR-USE-03.
// Uses the synthetic data loaded by CI (src/infra/testdata): school 00008 teaches grades 7–9 only, teacher t002 is
// homeroom of 8A, which has 10 synthetic students; the director first imports 30 more so 8A has 40.
// The import E2E (school-year.spec.ts) uses schools 00002 / 00005, so the two never touch the same school.
import { expect, test, type Page } from "@playwright/test";
import kmAttendance from "../src/messages/km/attendance.json";
import kmPeople from "../src/messages/km/people.json";
import { env, login } from "./helpers";
import { STUDENT_HEADINGS, xlsx } from "./xlsx";

const SCHOOL = "00008";
const CLASS = "8A";
const A = kmAttendance.attendance;

/** Today in Cambodia (the school's day), as YYYY-MM-DD. */
const cambodiaToday = () =>
  new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Phnom_Penh", year: "numeric", month: "2-digit", day: "2-digit" })
    .format(new Date());

/** The latest school day (Monday–Saturday, no holidays in the synthetic data) not after today. */
function latestSchoolDay(today: string): string {
  const d = new Date(`${today}T00:00:00Z`);
  if (d.getUTCDay() === 0) d.setUTCDate(d.getUTCDate() - 1); // Sunday → Saturday (still inside the 3-day window)
  return d.toISOString().slice(0, 10);
}

/** Taps a student until the sheet shows the wanted status (safe when the test runs twice on the same data). */
async function markAs(page: Page, index: number, status: keyof typeof A.status) {
  const row = page.locator("ol li:visible").nth(index).getByRole("button").first();
  for (let i = 0; i < 4; i++) {
    if ((await row.getAttribute("aria-label"))?.endsWith(`: ${A.status[status]}`)) return;
    await row.click();
  }
  await expect(row).toHaveAttribute("aria-label", new RegExp(`: ${A.status[status]}$`));
}

test("E2E 7: a teacher takes attendance of a 40-student class on the phone in under a minute", async (
  { page, context }, info) => {
  test.setTimeout(180_000);
  test.skip(info.project.name !== "android", "phone-first: runs in the android project");
  const password = env("E2E_SYNTH_PASSWORD");
  const day = latestSchoolDay(cambodiaToday());
  const run = Date.now().toString(36);

  // 1. The director imports 30 students into 8A (10 synthetic + 30 = 40)
  await login(page, `syn.s${SCHOOL}.director`, password);
  await expect(page).toHaveURL(/\/$/);
  const years = await (await page.request.get("/api/v1/academic-years")).json() as
    { items: { startDate: string; endDate: string; current: boolean }[] };
  const year = years.items.find((y) => y.current);
  test.skip(!year || day < year.startDate || day > year.endDate, `no current school year contains ${day}`);

  const rows = [STUDENT_HEADINGS];
  for (let i = 0; i < 30; i++) {
    rows.push(["", `សិស្សវត្តមាន ${run} ${i}`, `Attendance ${run} ${i}`, i % 2 ? "ស្រី" : "ប្រុស",
      `2012-${String(1 + (i % 12)).padStart(2, "0")}-10`, "", "ភូមិ២", "", CLASS,
      `អាណាព្យាបាល ${run} ${i}`, "ម្តាយ", `000 ${String(500000 + i).padStart(6, "0")}`]);
  }
  await page.goto("/students/import");
  await page.locator("#import-file:visible").setInputFiles({
    name: "students.xlsx",
    mimeType: "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    buffer: xlsx(rows),
  });
  await page.getByRole("button", { name: kmPeople.people.import.start }).first().click();
  await expect(page.getByText(kmPeople.people.import.succeeded)).toBeVisible({ timeout: 90_000 });

  // 2. The homeroom teacher, on the phone: Today → 8A → the sheet (everyone present by default)
  await context.clearCookies();
  await login(page, `syn.s${SCHOOL}.t002`, password);
  await expect(page).toHaveURL(/\/$/);
  await page.goto("/attendance/today");
  // :visible — Next.js keeps recently left pages alive but hidden
  const card = page.locator("li:visible").filter({ hasText: CLASS }).first();
  await expect(card).toBeVisible();

  const started = Date.now();
  await card.getByRole("link").click();
  await expect(page).toHaveURL(/\/attendance\/classes\/\d+\?date=/);
  if (!page.url().endsWith(`date=${day}`)) await page.goto(page.url().replace(/date=[\d-]+/, `date=${day}`));
  const students = page.locator("ol li:visible");
  await expect(students.first()).toBeVisible();
  // The import enrols from today: on a Sunday the sheet is Saturday's, before the 30 new students joined.
  expect(await students.count()).toBeGreaterThanOrEqual(day === cambodiaToday() ? 40 : 10);

  // 3. Three marks — late, absent with permission, absent without permission — and one Save
  await markAs(page, 0, "LATE");
  await markAs(page, 1, "ABSENT_PERMISSION");
  await markAs(page, 2, "ABSENT_NO_PERMISSION");
  const save = page.getByRole("button", { name: new RegExp(`^(${A.sheet.save}|${A.sheet.saveAgain})$`) });
  if (await save.isVisible()) {
    await save.click();
    await expect(page.getByText(A.sheet.saved)).toBeVisible();
  }
  await expect(page.getByRole("button", { name: A.sheet.upToDate })).toBeDisabled();
  const seconds = (Date.now() - started) / 1000;
  console.log(`attendance of ${await students.count()} students taken in ${seconds.toFixed(1)} s`);
  expect(seconds).toBeLessThan(60);

  // 4. The marks are saved on the server (reload shows them)
  await page.reload();
  await expect(students.nth(0).getByRole("button").first()).toHaveAttribute("aria-label", new RegExp(`: ${A.status.LATE}$`));
  await expect(students.nth(2).getByRole("button").first())
    .toHaveAttribute("aria-label", new RegExp(`: ${A.status.ABSENT_NO_PERMISSION}$`));
  const lateName = (await students.nth(0).getByRole("button").first().getAttribute("aria-label"))!
    .replace(new RegExp(`: ${A.status.LATE}$`), "");

  // 5. The director's daily status shows 8A as taken
  await context.clearCookies();
  await login(page, `syn.s${SCHOOL}.director`, password);
  await expect(page).toHaveURL(/\/$/);
  await page.goto(`/attendance?date=${day}`);
  const row = page.locator("li:visible").filter({ hasText: CLASS }).first();
  await expect(row).toContainText(A.daily.takenAt.replace(" {time}", ""));

  // 6. … and opens the monthly totals of 8A: the month has days taken, the late student at least one late day
  await row.getByRole("link", { name: A.daily.month, exact: true }).click();
  await expect(page).toHaveURL(new RegExp(`/attendance/classes/\\d+/summary\\?month=${day.slice(0, 7)}`));
  await expect(page.getByTestId("days-taken").locator("visible=true")).not.toHaveText("០");
  const lateRow = page.locator("tr:visible")
    .filter({ has: page.getByRole("cell", { name: lateName, exact: true }) }).first();
  await expect(lateRow).toBeVisible();
  await expect(lateRow.locator("td").nth(3)).not.toHaveText("០"); // late column, Khmer digits
});
