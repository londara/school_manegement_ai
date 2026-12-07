// req: S1-T19 — shared steps for the login E2E tests. Texts come from the real message files.
import { expect, type Page } from "@playwright/test";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import en from "../src/messages/en.json";
import km from "../src/messages/km.json";

export const MSG = { km, en };
export type Lang = keyof typeof MSG;

/** Accounts made by the setup project, one director per browser project. */
export type State = {
  schoolName: string;
  directors: Record<string, { username: string; tempPassword: string; displayName: string }>;
};

const STATE_FILE = join(__dirname, ".state", "state.json");

export function saveState(state: State) {
  mkdirSync(dirname(STATE_FILE), { recursive: true });
  writeFileSync(STATE_FILE, JSON.stringify(state), "utf8");
}

export function loadState(): State {
  return JSON.parse(readFileSync(STATE_FILE, "utf8")) as State;
}

export function env(name: string): string {
  const value = process.env[name];
  if (!value) throw new Error(`${name} is not set`);
  return value;
}

/** A strong throw-away password for this run. */
export function newPassword(): string {
  return `E2e-${crypto.randomUUID()}`;
}

/**
 * Fills the login form (the page language is whatever the device remembers).
 * Selectors use :visible — Next.js 16 keeps recently left pages alive but hidden (e.g. /login after logging in),
 * so the same id or a second submit button can be in the DOM.
 */
export async function login(page: Page, username: string, password: string) {
  await page.goto("/login");
  await page.locator("#username:visible").fill(username);
  await page.locator("#password:visible").fill(password);
  await page.locator('form button[type="submit"]:visible').click();
}

/** Completes the forced first-login password change and lands on the home page. */
export async function changePassword(page: Page, current: string, next: string) {
  await expect(page).toHaveURL(/\/change-password$/);
  await page.locator("#currentPassword:visible").fill(current);
  await page.locator("#newPassword:visible").fill(next);
  await page.locator("#confirmPassword:visible").fill(next);
  await page.locator('form button[type="submit"]:visible').click();
  await expect(page).toHaveURL(/\/$/);
}

/** On a phone the menu is in a sheet: open it first. */
export async function openMenu(page: Page, lang: Lang) {
  const trigger = page.getByRole("button", { name: MSG[lang].nav.openMenu });
  if ((page.viewportSize()?.width ?? 1280) < 768) await trigger.click();
}

/** Picks an option of a Radix select by the trigger's id. */
export async function choose(page: Page, triggerId: string, option: string | RegExp) {
  await page.locator(`#${triggerId}:visible`).click();
  await page.getByRole("option", { name: option }).click();
}
