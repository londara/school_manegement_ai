// req: S1-T19 / TEST-PLAN §7 — login E2E on desktop Chrome and Android emulation.
// TC-001-01 (login), TC-001-03 (first-login change), FR-AUTH-005 (logout), FR-AUTH-008 (role-based menu),
// NFR-USE-01 / -05 (Khmer first, language switch).
import { expect, test } from "@playwright/test";
import { MSG, changePassword, loadState, login, newPassword, openMenu } from "./helpers";

test.describe.configure({ mode: "serial" }); // the steps share one director account

const km = MSG.km;
const en = MSG.en;

test.describe("login flows", () => {
  let director: { username: string; tempPassword: string; displayName: string };
  let password = "";

  test.beforeAll(({}, info) => {
    director = loadState().directors[info.project.name];
    password = newPassword();
  });

  test("E2E 2: wrong password shows the server's message and stays on the login page", async ({ page }) => {
    await login(page, `nobody.${Date.now()}`, "Wrong-password-1");
    await expect(page.getByRole("alert")).toBeVisible();
    await expect(page).toHaveURL(/\/login/);
    await expect(page.locator("#password:visible")).toHaveValue("");
  });

  test("E2E 3: new director: temporary password → forced change → director menu", async ({ page }) => {
    await login(page, director.username, director.tempPassword);
    await changePassword(page, director.tempPassword, password);
    await expect(page.getByRole("heading", { level: 1 })).toContainText(director.displayName);

    await openMenu(page, "km");
    // the sidebar menu (the home page also shows the same items as quick-link cards)
    const menu = page.locator('[data-sidebar="menu-button"]:visible');
    await expect(menu.filter({ hasText: km.nav.users })).toHaveCount(1);
    // Role-based menu: system screens are not offered to a director (neither in the menu nor as quick links)
    await expect(page.getByRole("link", { name: km.nav.roles })).toHaveCount(0);
    await expect(page.getByRole("link", { name: km.nav.locations })).toHaveCount(0);
  });

  test("E2E 4: pages need a session; after login the user returns to the page they asked for", async ({ page }) => {
    await page.goto("/users");
    await expect(page).toHaveURL(/\/login\?next=%2Fusers$/);
    await page.locator("#username:visible").fill(director.username);
    await page.locator("#password:visible").fill(password);
    await page.locator('form button[type="submit"]:visible').click();
    await expect(page).toHaveURL(/\/users$/);
    await expect(page.getByRole("heading", { level: 1 })).toHaveText(km.users.title);
  });

  test("E2E 5: switch to English, then log out; the session is gone", async ({ page }) => {
    await login(page, director.username, password);
    await expect(page).toHaveURL(/\/$/);

    await page.getByRole("button", { name: km.common.language }).click();
    await page.getByRole("menuitemradio", { name: "English" }).click();
    await expect(page.getByRole("heading", { level: 1 })).toContainText(en.home.welcome.replace(" {name}", ""));

    await openMenu(page, "en");
    await page.getByRole("button", { name: new RegExp(director.displayName) }).click();
    await page.getByRole("menuitem", { name: en.nav.logout, exact: true }).click();
    await expect(page).toHaveURL(/\/login$/);

    await page.goto("/");
    await expect(page).toHaveURL(/\/login\?next=%2F$/);
  });
});
