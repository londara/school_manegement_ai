// req: S5-T13 / TEST-PLAN §7 — "promotion preview → confirm" on the real stack. FR-CLS-005, BR-006/007, API-CLS-09.
// Uses the synthetic data loaded by CI (src/infra/testdata): school 00007 is a primary school (grades 1–6, one class
// per grade). The super admin creates the next school year if it is missing; the director creates next year's 1A and
// 2A, then promotes 1A (one repeater, the rest promoted) and 6A (graduates). The synthetic year has no year results
// (no semester 2 test), so the staff choose every result — the screen's "choose a result" path. No other E2E uses
// school 00007. Safe to run again: decided students are shown as done and are not changed again.
import { expect, type Page, test } from "@playwright/test";
import kmClasses from "../src/messages/km/classes.json";
import { env, loadState, login } from "./helpers";

const SCHOOL = "00007";
const P = kmClasses.classes.promotion;

type Year = { id: string; name: string; startDate: string; endDate: string; current: boolean };

/** A POST through the frontend with the session's CSRF token, as the app's own requests do. */
async function post(page: Page, url: string, body: unknown) {
  const xsrf = (await page.context().cookies()).find((c) => c.name === "XSRF-TOKEN")?.value ?? "";
  return page.request.post(url, { data: body, headers: { "X-XSRF-TOKEN": xsrf } });
}

const plusYear = (date: string) => `${Number(date.slice(0, 4)) + 1}${date.slice(4)}`;

test("E2E 11: promotion — preview, choose results, confirm", async ({ page, context }, info) => {
  test.setTimeout(240_000);
  test.skip(info.project.name !== "android", "runs once, in the android project");
  const password = env("E2E_SYNTH_PASSWORD");

  // 0. Next school year: the super admin creates it once (a second run finds it)
  await login(page, `syn.s${SCHOOL}.director`, password);
  await expect(page).toHaveURL(/\/$/);
  const years = (await (await page.request.get("/api/v1/academic-years")).json()).items as Year[];
  const current = years.find((y) => y.current)!;
  const [a, b] = current.name.split("-").map(Number);
  const nextName = `${a + 1}-${b + 1}`;
  let next = years.find((y) => y.name === nextName);
  if (!next) {
    await context.clearCookies();
    await login(page, env("E2E_ADMIN_USERNAME"), loadState().adminPassword);
    await expect(page).toHaveURL(/\/$/);
    await page.request.get("/api/v1/auth/csrf");
    const made = await post(page, "/api/v1/academic-years",
      { name: nextName, startDate: plusYear(current.startDate), endDate: plusYear(current.endDate) });
    expect(made.status()).toBe(201);
    next = await made.json() as Year;
    await context.clearCookies();
    await login(page, `syn.s${SCHOOL}.director`, password);
    await expect(page).toHaveURL(/\/$/);
  }

  // 1. The director creates next year's 1A and 2A (already there on a second run)
  await page.request.get("/api/v1/auth/csrf");
  const me = await (await page.request.get("/api/v1/me")).json() as { roles: { scopeId: string }[] };
  const schoolId = me.roles[0].scopeId;
  for (const [grade, name] of [[1, "1A"], [2, "2A"]] as const) {
    const made = await post(page, `/api/v1/schools/${schoolId}/classes`, { academicYearId: next!.id, gradeId: grade, name });
    expect([201, 409]).toContain(made.status());
  }

  // 2. Promotion: only 1A and 6A; the next year's classes are guessed (1A → 2A, repeaters → 1A)
  await page.goto("/classes/promotion");
  await expect(page.getByRole("heading", { name: P.title })).toBeVisible();
  const plan = page.getByRole("table", { name: P.classes }).locator("visible=true");
  await expect(plan.getByRole("row").nth(1)).toBeVisible();
  for (const box of await plan.getByRole("checkbox").all()) {
    const label = (await box.getAttribute("aria-label")) ?? "";
    const keep = label.endsWith(" 1A") || label.endsWith(" 6A");
    if ((await box.getAttribute("aria-checked")) === String(!keep)) await box.click();
  }
  await expect(plan.getByRole("combobox", { name: P.promotedToFor.replace("{name}", "1A") })).toHaveText("2A");
  await expect(plan.getByRole("combobox", { name: P.repeatToFor.replace("{name}", "1A") })).toHaveText("1A");
  await page.getByRole("button", { name: P.preview }).locator("visible=true").click();

  // 3. The preview: no year results, so the staff choose — 1A: the first repeats, the others go up; 6A graduates
  const preview = page.getByRole("region", { name: P.previewTitle }).locator("visible=true");
  await expect(preview).toBeVisible({ timeout: 30_000 });
  const card = (name: string) => preview.locator('[data-slot="card"]').filter({ has: page.getByRole("heading", { name }) });
  await expect(card("1A")).toBeVisible();
  await expect(card("6A")).toBeVisible();
  for (const [name, pick] of [["1A", (i: number) => (i === 0 ? P.results.REPEAT : P.results.PROMOTED)],
    ["6A", () => P.results.GRADUATED]] as const) {
    const selects = card(name).getByRole("combobox");
    const count = await selects.count();
    for (let i = 0; i < count; i++) {
      await selects.nth(i).click();
      await page.getByRole("option", { name: pick(i), exact: true }).click();
      await expect(selects.nth(i)).toHaveText(pick(i));
    }
    console.log(`${name}: ${count} results chosen`);
  }
  await expect(preview.getByTestId("promotion-missing")).toHaveCount(0);

  // 4. Confirm: the job records the results and creates next year's places
  const confirm = preview.getByRole("button", { name: P.confirm });
  await expect(confirm).toBeEnabled();
  await confirm.click();
  await page.getByRole("alertdialog").getByRole("button", { name: P.confirm }).click();
  const done = page.getByTestId("promotion-done").locator("visible=true");
  await expect(done).toBeVisible({ timeout: 60_000 });
  console.log(await done.textContent());

  // next year's 2A has the promoted students, 1A the repeater; this year's rows are kept (shown as done)
  const nextClasses = await (await page.request.get(`/api/v1/schools/${schoolId}/classes?academicYearId=${next!.id}`))
    .json() as { items: { name: string; students: number }[] };
  const size = (name: string) => nextClasses.items.find((c) => c.name === name)?.students ?? 0;
  expect(size("2A")).toBeGreaterThan(0);
  expect(size("1A")).toBeGreaterThan(0);
  await expect(card("1A").getByRole("combobox")).toHaveCount(0);
});
