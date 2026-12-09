// req: S1-T19 / TEST-PLAN §7 — E2E 1: the first super admin's journey.
// FR-AUTH-001/003 (first login + forced change), FR-ORG-002 (location import), FR-ORG-001 (school),
// FR-AUTH-006 (user with one-time temporary password). Runs once, before the desktop and android projects.
import { expect, test as setup } from "@playwright/test";
import { MSG, changePassword, choose, env, login, newPassword, saveState, type State } from "./helpers";

const km = MSG.km; // the bootstrap admin's language is Khmer

setup("super admin: first login, locations, school, two directors", async ({ page }) => {
  // 1. First login with the bootstrap password → forced password change → home
  await login(page, env("E2E_ADMIN_USERNAME"), env("E2E_ADMIN_PASSWORD"));
  const adminPassword = newPassword();
  await changePassword(page, env("E2E_ADMIN_PASSWORD"), adminPassword);
  await expect(page.getByRole("heading", { level: 1 })).toContainText(km.home.welcome.replace(" {name}", ""));

  // 2. Import one district and one commune (the seed has provinces only)
  await page.goto("/settings/locations");
  await page.locator("#csv:visible").setInputFiles({
    name: "gazetteer.csv",
    mimeType: "text/csv",
    buffer: Buffer.from(
      "level,code,parent_code,name_kh,name_en\n" +
        "DISTRICT,1201,12,ខណ្ឌដូនពេញ,Doun Penh\n" +
        "COMMUNE,120101,1201,សង្កាត់ផ្សារថ្មីទី១,Phsar Thmei I\n",
    ),
  });
  await page.getByRole("button", { name: km.locations.import }).click();
  await expect(page.getByText(/បាននាំចូលស្រុក ១ និងឃុំ ១/)).toBeVisible();

  // 3. Create a school
  const schoolName = `វិទ្យាល័យសាកល្បង ${Date.now()}`;
  await page.goto("/schools/new");
  await page.locator("#nameKh:visible").fill(schoolName);
  await choose(page, "provinceId", "ភ្នំពេញ");
  await choose(page, "districtId", "ខណ្ឌដូនពេញ");
  await page.getByRole("checkbox", { name: "មធ្យមសិក្សាទុតិយភូមិ" }).check();
  await page.getByRole("button", { name: km.common.create, exact: true }).click();
  await expect(page).toHaveURL(/\/schools\/\d+$/);
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(schoolName);

  // 4. One director per browser project, each with a one-time temporary password
  const directors: State["directors"] = {};
  for (const project of ["desktop", "android"]) {
    const username = `e2e.director.${project}.${Date.now()}`;
    const displayName = `នាយក ${project}`;
    await page.goto("/users/new");
    await page.locator("#username:visible").fill(username);
    await page.locator("#displayName:visible").fill(displayName);
    await choose(page, "roleCode", "នាយកសាលា");
    await choose(page, "schoolId", new RegExp(schoolName));
    await page.getByRole("button", { name: km.common.create, exact: true }).click();

    const dialog = page.getByRole("dialog");
    const tempPassword = (await dialog.getByTestId("temp-password").textContent())?.trim() ?? "";
    expect(tempPassword.length).toBeGreaterThanOrEqual(8);
    await dialog.getByRole("button", { name: km.common.close, exact: true }).last().click();
    await expect(page).toHaveURL(/\/users\/\d+$/);
    directors[project] = { username, tempPassword, displayName };
  }
  saveState({ schoolName, directors, adminPassword });
});
