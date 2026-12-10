// req: S7-T14 / TEST-PLAN §7 — E2E 15 "transfer A → B: B finds the student by code, accepts, sees the history; the
// parent sees school B", and the cross-feature check "transfer → attendance and scores at the new school → reports
// count the student once" (FR-TRF-001..004, BR-002, BR-060/061, FR-RPT-001, API-TRF-01..03, API-RPT-01).
// Uses the synthetic data loaded by CI (--parents): schools 00001 and 00010 are both primary schools and no other E2E
// uses them. The student is the first child of the parent syn.s00001.p0003. Moves the student: runs once (desktop).
import { expect, type Page, test } from "@playwright/test";
import kmRecords from "../src/messages/km/records.json";
import { env, loadState, login } from "./helpers";

const FROM = "00001";
const TO = "00010";
const R = kmRecords.records;

async function getJson<T>(page: Page, path: string): Promise<T> {
  const res = await page.request.get(path);
  expect(res.status(), path).toBe(200);
  return (await res.json()) as T;
}

async function post(page: Page, path: string, body: unknown) {
  const xsrf = (await page.context().cookies()).find((c) => c.name === "XSRF-TOKEN")?.value ?? "";
  return page.request.post(path, { data: body, headers: { "X-XSRF-TOKEN": xsrf } });
}

type School = { id: string; nameKh: string };
type Totals = { studentsTotal: number; transferredIn: number; transferredOut: number };

/** As the super admin: refresh the nightly summary now, wait for it, and read both schools' totals. */
async function refreshedTotals(page: Page, schools: School[]): Promise<Totals[]> {
  const queued = await post(page, "/api/v1/reports/refresh", {});
  expect(queued.status()).toBe(202);
  const jobId = (await queued.json()).jobId as string;
  await expect.poll(async () => (await getJson<{ status: string }>(page, `/api/v1/jobs/${jobId}`)).status,
    { timeout: 120_000, intervals: [1_000] }).toBe("SUCCEEDED");
  return Promise.all(schools.map(async (s) =>
    (await getJson<{ totals: Totals }>(page, `/api/v1/schools/${s.id}/dashboard`)).totals));
}

test("E2E 15: a transfer between two schools — B accepts by code, sees the history, the parent sees school B, " +
  "reports count the student once", async ({ page, context }, info) => {
  test.setTimeout(300_000);
  test.skip(info.project.name !== "desktop", "moves a student between schools: runs once, in the desktop project");
  const password = env("E2E_SYNTH_PASSWORD");

  // 0. The parent's child
  await login(page, `syn.s${FROM}.p0003`, password);
  await expect(page).toHaveURL(/\/$/);
  const childId = (await getJson<{ studentId: string }[]>(page, "/api/v1/me/children"))[0].studentId;
  await context.clearCookies();

  // 1. The two schools as the transfer screen finds them (by EMIS code), and their counts before, from a refresh
  //    (the CI data starts with made-up summary rows)
  await login(page, env("E2E_ADMIN_USERNAME"), loadState().adminPassword);
  await expect(page).toHaveURL(/\/$/);
  const school = async (no: string) => {
    const found = await getJson<(School & { emisCode: string | null })[]>(page, `/api/v1/transfers/schools?q=SYN-0${no}`);
    const s = found.find((x) => x.emisCode === `SYN-0${no}`);
    expect(s, `school SYN-0${no}`).toBeDefined();
    return s!;
  };
  const from = await school(FROM);
  const to = await school(TO);
  const before = await refreshedTotals(page, [from, to]);
  await context.clearCookies();

  // 2. School A's director transfers the student out to school B, found by its EMIS code
  await login(page, `syn.s${FROM}.director`, password);
  await expect(page).toHaveURL(/\/$/);
  const student = await getJson<{ studentCode: string; nameKh: string }>(page, `/api/v1/students/${childId}`);
  await page.goto(`/students/${childId}`);
  await page.getByRole("button", { name: R.transfer.out, exact: true }).locator("visible=true").first().click();
  const out = page.getByRole("dialog");
  await out.locator("#tr-school").fill(`SYN-0${TO}`);
  await out.getByRole("button", { name: new RegExp(to.nameKh) }).click();
  await out.locator("#tr-reason").fill("ផ្លាស់ទីលំនៅ (E2E 15)");
  await out.getByRole("button", { name: R.transfer.out, exact: true }).click();
  await expect(page.getByText(R.transfer.requested)).toBeVisible();
  await context.clearCookies();

  // 3. School B's director finds the waiting transfer by the student code and accepts it into a class
  await login(page, `syn.s${TO}.director`, password);
  await expect(page).toHaveURL(/\/$/);
  await page.goto("/transfers");
  await page.getByRole("textbox", { name: R.transfers.findByCode }).locator("visible=true").fill(student.studentCode);
  const row = page.getByRole("listitem").filter({ hasText: student.nameKh }).locator("visible=true");
  await expect(row).toHaveCount(1);
  await row.getByRole("button", { name: R.transfers.open }).click();
  const dialog = page.getByRole("dialog");
  await expect(dialog.getByText(from.nameKh).first()).toBeVisible();  // the summary names the sending school
  await dialog.getByRole("button", { name: R.transfers.accept }).click();
  await dialog.locator("#ac-class").click();
  await page.getByRole("option").first().click();
  await dialog.getByRole("button", { name: R.transfers.accept }).last().click();
  await expect(page.getByText(R.transfers.accepted.split("{")[0].trim())).toBeVisible();

  // 4. B sees the student's history: the year at A (transferred out) and now at B
  await page.goto(`/students/${childId}`);
  await page.getByRole("tab", { name: R.tabs.history }).locator("visible=true").click();
  const history = page.getByRole("tabpanel").locator("visible=true");
  await expect(history.getByText(from.nameKh).first()).toBeVisible();
  await expect(history.getByText(to.nameKh).first()).toBeVisible();
  await expect(history.getByText(R.history.statuses.TRANSFERRED_OUT).first()).toBeVisible();

  // 5. At B the student is on the attendance sheet and the score sheet of the new class
  const placed = await getJson<{ classId: string | null; schoolId: string }>(page, `/api/v1/students/${childId}`);
  expect(placed.schoolId).toBe(to.id);
  expect(placed.classId).not.toBeNull();
  const day = new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Phnom_Penh" }).format(new Date());
  const sheet = await getJson<{ students: { studentId: string }[] }>(page, `/api/v1/classes/${placed.classId}/attendance?date=${day}`);
  expect(sheet.students.map((s) => s.studentId)).toContain(childId);
  const years = (await getJson<{ items: { id: string; current: boolean }[] }>(page, "/api/v1/academic-years")).items;
  const year = years.find((y) => y.current)!;
  const periods = await getJson<{ id: string; sortOrder: number }[]>(page,
    `/api/v1/academic-years/${year.id}/assessment-periods?schoolId=${to.id}`);
  const period = periods.sort((a, b) => a.sortOrder - b.sortOrder)[0];
  const overview = await getJson<{ subjects: { subjectId: string }[] }>(page,
    `/api/v1/classes/${placed.classId}/scores/overview?assessmentPeriodId=${period.id}`);
  const scores = await getJson<{ students: { studentId: string }[] }>(page,
    `/api/v1/classes/${placed.classId}/scores?assessmentPeriodId=${period.id}&subjectId=${overview.subjects[0].subjectId}`);
  expect(scores.students.map((s) => s.studentId)).toContain(childId);
  await context.clearCookies();

  // 6. Reports count the student once: one fewer at A, one more at B (BR-061)
  await login(page, env("E2E_ADMIN_USERNAME"), loadState().adminPassword);
  await expect(page).toHaveURL(/\/$/);
  const after = await refreshedTotals(page, [from, to]);
  expect(after[0].studentsTotal).toBe(before[0].studentsTotal - 1);
  expect(after[1].studentsTotal).toBe(before[1].studentsTotal + 1);
  expect(after[0].transferredOut).toBe(before[0].transferredOut + 1);
  expect(after[1].transferredIn).toBe(before[1].transferredIn + 1);
  await context.clearCookies();

  // 7. The parent sees the child at school B
  await login(page, `syn.s${FROM}.p0003`, password);
  await expect(page).toHaveURL(/\/$/);
  await page.goto(`/my-children?child=${childId}`);
  await expect(page.getByTestId("child-class").locator("visible=true")).toContainText(to.nameKh);
});
