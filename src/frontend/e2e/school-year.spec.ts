// req: S2-T15 / TEST-PLAN §7 — "import 300 students → enrolled in a class → teacher home" on the real stack
// (desktop Chrome + Android emulation). FR-STU-003, FR-CLS-002, FR-CLS-006, NFR-USE-03 (phone-first).
// Uses the synthetic data loaded by CI (src/infra/testdata: lower-secondary schools have classes 7A, 8A, 9A,
// teacher t001 is homeroom of 7A, 10 synthetic students per class). Each browser project uses its own school.
import { expect, test } from "@playwright/test";
import kmClasses from "../src/messages/km/classes.json";
import kmPeople from "../src/messages/km/people.json";
import { env, login } from "./helpers";
import { STUDENT_HEADINGS, xlsx } from "./xlsx";

const SCHOOL: Record<string, string> = { desktop: "00002", android: "00005" };   // both lower-secondary
const KHMER_DIGITS = (n: number) => String(n).replace(/\d/g, (d) => String.fromCharCode(0x17e0 + Number(d)));

test.describe.configure({ mode: "serial" });

test("E2E 6: director imports 300 students into 7A; the homeroom teacher sees them on the phone home", async (
  { page, context }, info) => {
  test.setTimeout(180_000);
  const school = SCHOOL[info.project.name];
  test.skip(!school, "runs in the desktop and android projects");
  const password = env("E2E_SYNTH_PASSWORD");
  const run = Date.now().toString(36);

  // 300 rows: unique names per run, every other student shares a guardian (siblings), all into class 7A
  const rows = [STUDENT_HEADINGS];
  for (let i = 0; i < 300; i++) {
    rows.push(["", `សិស្ស ${run} ${i}`, `Student ${run} ${i}`, i % 2 ? "ស្រី" : "ប្រុស",
      `2013-${String(1 + (i % 12)).padStart(2, "0")}-15`, "", "ភូមិ១", "", "7A",
      `អាណាព្យាបាល ${run} ${Math.floor(i / 2)}`, "ម្តាយ", `000 ${String(Math.floor(i / 2)).padStart(6, "0")}`]);
  }

  // 1. The director uploads the file; the job runs in the background with progress, then shows the counts
  await login(page, `syn.s${school}.director`, password);
  await expect(page).toHaveURL(/\/$/);
  await page.goto("/students/import");
  await page.locator("#import-file:visible").setInputFiles({
    name: "students.xlsx",
    mimeType: "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    buffer: xlsx(rows),
  });
  await page.getByRole("button", { name: kmPeople.people.import.start }).first().click();
  await expect(page.getByText(kmPeople.people.import.succeeded)).toBeVisible({ timeout: 90_000 });
  await expect(page.getByTestId("result-students")).toHaveText(KHMER_DIGITS(300));
  await expect(page.getByTestId("result-enrollments")).toHaveText(KHMER_DIGITS(300));

  // 2. The class list shows 7A with the imported students (10 synthetic + 300)
  await page.goto("/classes");
  await expect(page.getByText(KHMER_DIGITS(310)).first()).toBeVisible();

  // 3. The homeroom teacher logs in on the same device and sees 7A first on "My classes"
  await context.clearCookies();
  await login(page, `syn.s${school}.t001`, password);
  await expect(page).toHaveURL(/\/$/);
  await page.goto("/teaching");
  const card = page.getByRole("listitem").filter({ hasText: "7A" });
  await expect(card).toBeVisible();
  await expect(card.getByText(kmClasses.classes.homeroomBadge)).toBeVisible();
  await expect(card.getByText(kmClasses.classes.studentCount.replace("{count}", KHMER_DIGITS(310)))).toBeVisible();

  // 4. The teacher can open the class (read-only) and finds an imported student
  // the class link, not the card's "Take attendance" button (S3-T08)
  await card.locator('a[href^="/classes/"]').click();
  await expect(page).toHaveURL(/\/classes\/\d+$/);
  await expect(page.getByText(`សិស្ស ${run} 0`, { exact: true })).toBeVisible();
});
