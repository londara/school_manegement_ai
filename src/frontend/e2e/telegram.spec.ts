// req: S6-T13 / TEST-PLAN §7 E2E 3 — "a parent links Telegram (mock), gets an absence alert, opens the report book in
// Khmer"; "password reset by Telegram"; RA-5-07 cross-feature: "the director publishes → the linked parent gets
// results ready → opens the report book; an announcement to the parents of one class reaches only them".
// FR-PAR-001, FR-ATT-007, FR-AUTH-006, FR-COM-003, UC-006, UC-009, API-AUTH-06/07, API-COM-01/06/08, NFR-USE-05.
//
// Runs against the real stack with the mock Bot API of the backend's local profile (/mock-telegram): what the bot
// "sends" is read back from it, and a parent "writing to the bot" is a webhook update like Telegram's.
// Uses the synthetic data loaded by CI with --scores --parents --telegram: school 00009, used by no other E2E.
// Its parents p0001, p0003 … are linked to chats 800000090001, 800000090003 …; p0002 is not linked.
// CI sets absence_alert_delay_minutes to 0, so the alert comes at once (on servers: 30 minutes after saving).
// The load smokes after the E2E use parents p0001–p0003 with the synthetic password, so nothing here changes them.
import { expect, test, type APIRequestContext, type Page } from "@playwright/test";
import kmCommunication from "../src/messages/km/communication.json";
import kmFamily from "../src/messages/km/family.json";
import kmScores from "../src/messages/km/scores.json";
import { env, login, MSG, newPassword } from "./helpers";

const SCHOOL = "00009";
const SCHOOL_NO = 9;
const C = kmCommunication.communication;
const F = kmFamily.family;
const S = kmScores.scores;
/** The backend itself: the mock Bot API and the webhook are not behind the Next.js origin. */
const API = process.env.E2E_API_URL ?? "http://localhost:8080";
const WEBHOOK_SECRET = process.env.E2E_TELEGRAM_SECRET ?? "local-mock-secret";   // the local profile's fake secret
const KHMER_NUMBER = /^[០-៩]+(\.[០-៩]+)?$/;

const chatOf = (guardian: number) => 800_000_000_000 + SCHOOL_NO * 10_000 + guardian;
const today = () =>
  new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Phnom_Penh", year: "numeric", month: "2-digit", day: "2-digit" })
    .format(new Date());

type Received = { chatId: number; text: string; at: string };

/** Messages the bot sent to one chat (newest last). */
async function sentTo(request: APIRequestContext, chatId: number): Promise<Received[]> {
  const res = await request.get(`${API}/mock-telegram/messages?chatId=${chatId}`);
  expect(res.status()).toBe(200);
  return ((await res.json()) as { items: Received[] }).items;
}

/** Waits until the bot sent a message to the chat that matches; returns it. */
async function waitForMessage(request: APIRequestContext, chatId: number, match: RegExp, timeout = 90_000) {
  let found: Received | undefined;
  await expect.poll(async () => {
    found = (await sentTo(request, chatId)).find((m) => match.test(m.text));
    return !!found;
  }, { timeout, intervals: [1_000] }).toBe(true);
  return found!;
}

/** A parent writes to the bot: the webhook update Telegram would send. */
async function writeToBot(request: APIRequestContext, chatId: number, text: string) {
  const id = Date.now() * 10 + Math.floor(Math.random() * 10);
  const res = await request.post(`${API}/api/v1/integrations/telegram/webhook/1`, {
    headers: { "X-Telegram-Bot-Api-Secret-Token": WEBHOOK_SECRET },
    data: { update_id: id, message: { message_id: id, date: Math.floor(Date.now() / 1000), text,
      chat: { id: chatId, type: "private" }, from: { id: chatId } } },
  });
  expect(res.status()).toBe(200);
}

/** Write request as the logged-in user of the page (same origin, with the CSRF header like the app). */
async function send(page: Page, method: "POST" | "PUT", path: string, data: unknown) {
  const xsrf = (await page.context().cookies()).find((c) => c.name === "XSRF-TOKEN")?.value ?? "";
  return page.request.fetch(path, { method, data, headers: { "X-XSRF-TOKEN": xsrf } });
}

type Child = { studentId: string; placement: { classId: string; className: string } | null };
async function myChildren(page: Page): Promise<Child[]> {
  const res = await page.request.get("/api/v1/me/children");
  expect(res.status()).toBe(200);
  return res.json();
}

/** As the director: lock, calculate and publish the first test of the school (safe to run again). */
async function publishFirstTest(page: Page) {
  const years = await (await page.request.get("/api/v1/academic-years")).json() as { items: { id: string; current: boolean }[] };
  const year = years.items.find((y) => y.current)!;
  const schoolId = (await (await page.request.get("/api/v1/me")).json()).roles[0].scopeId as string;
  const periods = await (await page.request.get(`/api/v1/academic-years/${year.id}/assessment-periods?schoolId=${schoolId}`))
    .json() as { id: string; sortOrder: number; locked: boolean }[];
  const period = periods.sort((a, b) => a.sortOrder - b.sortOrder)[0];
  if (!period.locked) await send(page, "POST", `/api/v1/schools/${schoolId}/assessment-periods/${period.id}/lock`, {});
  const body = { resultType: "PERIOD", assessmentPeriodId: period.id };
  // confirmRepublish: on a second run the results are calculated and published again, so a new message is sent
  const calc = await send(page, "POST", `/api/v1/schools/${schoolId}/results/calculate`, { ...body, confirmRepublish: true });
  if (calc.status() === 202) {
    const jobId = (await calc.json()).jobId;
    await expect.poll(async () => (await (await page.request.get(`/api/v1/jobs/${jobId}`)).json()).status,
      { timeout: 120_000, intervals: [1_000] }).toBe("SUCCEEDED");
  }
  const overview = await (await page.request.get(`/api/v1/schools/${schoolId}/scores/overview?assessmentPeriodId=${period.id}`))
    .json() as { classes: { classId: string }[] };
  for (const c of overview.classes) await send(page, "POST", `/api/v1/classes/${c.classId}/results/publish`, body);
}

test("E2E 12: a parent links Telegram, gets an absence alert and results ready, and opens the report book in Khmer",
  async ({ page, context, request }, info) => {
    test.setTimeout(300_000);
    test.skip(info.project.name !== "android", "phone-first: runs in the android project");
    const password = env("E2E_SYNTH_PASSWORD");
    const parent = `syn.s${SCHOOL}.p0002`;            // not linked by the synthetic data
    const chat = 700_000_000_000 + (Date.now() % 1_000_000_000);   // a new Telegram chat for this run

    // 1. The parent, on the phone: profile → Telegram → "Link Telegram" → code (an earlier run's link is undone first)
    await login(page, parent, password);
    await expect(page).toHaveURL(/\/$/);
    const [child] = await myChildren(page);
    expect(child?.placement).toBeTruthy();
    await page.goto("/me");
    const unlink = page.getByRole("button", { name: C.telegram.unlink }).locator("visible=true");
    const link = page.getByRole("button", { name: C.telegram.getCode }).locator("visible=true");
    await expect(unlink.or(link)).toBeVisible();
    if (await unlink.isVisible()) {
      await unlink.click();
      await page.getByRole("alertdialog").getByRole("button", { name: MSG.km.common.yes }).click();
    }
    await link.click();
    const code = (await page.getByTestId("my-link-code").locator("visible=true").textContent())!.trim();
    expect(code).toMatch(/^\d{8}$/);
    await expect(page.getByRole("link", { name: C.telegram.openBot }).locator("visible=true"))
      .toHaveAttribute("href", new RegExp(`^https://t\\.me/.+start=${code}$`));

    // 2. … sends the code to the bot (as Telegram's "Start" button does); the bot answers and the card shows "Linked"
    await writeToBot(request, chat, `/start ${code}`);
    await waitForMessage(request, chat, /.+/);
    await expect(page.getByText(C.telegram.linked, { exact: true }).locator("visible=true")).toBeVisible({ timeout: 30_000 });

    // 3. The director marks the child absent today; the alert reaches the parent's Telegram in Khmer
    const day = today();
    const years = await (await page.request.get("/api/v1/academic-years")).json() as
      { items: { startDate: string; endDate: string; current: boolean }[] };
    const year = years.items.find((y) => y.current);
    const schoolDay = new Date(`${day}T00:00:00Z`).getUTCDay() !== 0 && !!year && day >= year.startDate && day <= year.endDate;
    await context.clearCookies();
    await login(page, `syn.s${SCHOOL}.director`, password);
    await expect(page).toHaveURL(/\/$/);
    if (schoolDay) {
      const classId = child.placement!.classId;
      const sheet = await (await page.request.get(`/api/v1/classes/${classId}/attendance?date=${day}`)).json() as
        { version: number | null; students: { enrollmentId: string; studentId: string; status: string; note: string | null }[] };
      const absences = sheet.students
        .filter((s) => s.studentId !== child.studentId && s.status !== "PRESENT")
        .map((s) => ({ enrollmentId: Number(s.enrollmentId), status: s.status, note: s.note }));
      const mine = sheet.students.find((s) => s.studentId === child.studentId)!;
      absences.push({ enrollmentId: Number(mine.enrollmentId), status: "ABSENT_NO_PERMISSION", note: null });
      const saved = await send(page, "PUT", `/api/v1/classes/${classId}/attendance?date=${day}`,
        { version: sheet.version, absences });
      expect(saved.status()).toBe(200);
      const alert = await waitForMessage(request, chat, /អវត្តមាន/);
      expect(alert.text).toContain(child.placement!.className);
      expect(alert.text).toMatch(/[០-៩]/);              // the date in Khmer digits
    } else {
      console.log(`absence alert part skipped: ${day} is not a school day of the current year`);
    }

    // 4. The director publishes the first test; the parent gets "results ready" with a link to the report book
    await publishFirstTest(page);
    const ready = await waitForMessage(request, chat, /\/family\/\d+\/report-book\?/, 120_000);
    const path = new URL(ready.text.match(/https?:\/\/\S+/)![0]).pathname
      + new URL(ready.text.match(/https?:\/\/\S+/)![0]).search;

    // 5. The parent opens the link: the report book, in Khmer digits
    await context.clearCookies();
    await login(page, parent, password);
    await expect(page).toHaveURL(/\/$/);
    await page.goto(path);
    await expect(page.getByRole("heading", { name: new RegExp(S.book.title) }).locator("visible=true")).toBeVisible();
    await expect(page.getByTestId("book-total").locator("visible=true")).toHaveText(KHMER_NUMBER);
    // … and the home screen shows the bell with the unread "results ready"
    await page.goto("/my-children");
    await expect(page.getByTestId("bell-count").locator("visible=true")).toHaveText(/[០-៩]/);
    await expect(page.getByTestId("latest-result").locator("visible=true")).toContainText(F.latest);
  });

test("E2E 13: a parent who forgot the password gets a code on Telegram and sets a new one", async (
  { page, context, request }, info) => {
  test.setTimeout(180_000);
  test.skip(info.project.name !== "android", "phone-first: runs in the android project");
  const password = env("E2E_SYNTH_PASSWORD");
  const username = `syn.s${SCHOOL}.p0005`;          // linked by the synthetic data; no other test uses it
  const chat = chatOf(5);

  /** Login page → "Forgot password?" → code from the mock Telegram → new password. */
  async function reset(to: string) {
    const before = (await sentTo(request, chat)).length;
    await page.setExtraHTTPHeaders({ "x-forwarded-for": `10.9.0.${Math.floor(Math.random() * 250) + 1}` });
    await page.goto("/login");
    await page.getByRole("link", { name: C.reset.forgot }).locator("visible=true").click();
    await expect(page).toHaveURL(/\/forgot-password$/);
    await page.locator("#username:visible").fill(username);
    await page.getByRole("button", { name: C.reset.send }).locator("visible=true").click();
    await expect(page.locator("#code:visible")).toBeVisible();
    let text = "";
    await expect.poll(async () => {
      const list = await sentTo(request, chat);
      text = list.slice(before).find((m) => /[0-9០-៩]{6}/.test(m.text))?.text ?? "";
      return text;
    }, { timeout: 60_000, intervals: [1_000] }).not.toBe("");
    const code = text.match(/[0-9០-៩]{6}/)![0];
    await page.locator("#code:visible").fill(code);                // Khmer digits are accepted as they are
    await page.locator("#newPassword:visible").fill(to);
    await page.locator("#repeat:visible").fill(to);
    await page.getByRole("button", { name: C.reset.submit }).locator("visible=true").click();
    await expect(page.getByText(C.reset.done).locator("visible=true")).toBeVisible();
  }

  const fresh = newPassword();
  await reset(fresh);
  // the old password no longer works, the new one does
  await login(page, username, password);
  await expect(page.getByRole("alert").locator("visible=true")).toBeVisible();
  await expect(page).toHaveURL(/\/login/);
  await login(page, username, fresh);
  await expect(page).toHaveURL(/\/$/);
  // set the synthetic password back, so the data stays as loaded (a reset ends every session)
  await context.clearCookies();
  await reset(password);
  await login(page, username, password);
  await expect(page).toHaveURL(/\/$/);
});

test("E2E 14: an announcement to the parents of one class reaches only them, in the app and on Telegram", async (
  { page, context, request }, info) => {
  test.setTimeout(180_000);
  test.skip(info.project.name !== "android", "phone-first: runs in the android project");
  const password = env("E2E_SYNTH_PASSWORD");
  const title = `ប្រជុំមាតាបិតា ${Date.now().toString(36)}`;

  // The class of p0001's child, and a linked parent (p0003, p0007, p0009 …) whose child is in another class
  await login(page, `syn.s${SCHOOL}.p0001`, password);
  await expect(page).toHaveURL(/\/$/);
  const target = (await myChildren(page))[0].placement!;
  let other: { username: string; chat: number } | undefined;
  for (const g of [3, 7, 9, 11, 13, 15, 17]) {
    await context.clearCookies();
    await login(page, `syn.s${SCHOOL}.p${String(g).padStart(4, "0")}`, password);
    await expect(page).toHaveURL(/\/$/);
    const kids = await myChildren(page);
    if (kids.every((k) => k.placement?.classId !== target.classId)) {
      other = { username: `syn.s${SCHOOL}.p${String(g).padStart(4, "0")}`, chat: chatOf(g) };
      break;
    }
  }
  expect(other, "a linked parent with no child in the target class").toBeTruthy();

  // 1. The director writes the announcement on the phone: that class, parents, also on Telegram
  await context.clearCookies();
  await login(page, `syn.s${SCHOOL}.director`, password);
  await expect(page).toHaveURL(/\/$/);
  await page.goto("/announcements");
  await page.getByRole("button", { name: C.announcements.new }).locator("visible=true").click();
  const dialog = page.getByRole("dialog");
  await dialog.getByRole("combobox", { name: C.announcements.class }).click();
  await page.getByRole("option", { name: target.className, exact: true }).click();
  await dialog.getByRole("combobox", { name: C.announcements.audience }).click();
  await page.getByRole("option", { name: C.announcements.audiences.PARENTS }).click();
  await dialog.getByLabel(C.announcements.titleField).fill(title);
  await dialog.getByLabel(C.announcements.body).fill("សូមអញ្ជើញមាតាបិតាចូលរួមការប្រជុំនៅថ្ងៃសៅរ៍។");
  await dialog.getByLabel(C.announcements.sendTelegram).check();
  await dialog.getByRole("button", { name: C.announcements.post }).click();
  await expect(page.getByText(C.announcements.posted).locator("visible=true")).toBeVisible();

  // 2. Telegram: p0001 (that class) gets it; the other parent never does
  await waitForMessage(request, chatOf(1), new RegExp(title));
  await page.waitForTimeout(5_000);      // one fan-out job writes every message at once; give the sender time
  expect((await sentTo(request, other!.chat)).some((m) => m.text.includes(title))).toBe(false);

  // 3. In the app: p0001 reads it under Announcements; the other parent does not see it
  await context.clearCookies();
  await login(page, `syn.s${SCHOOL}.p0001`, password);
  await expect(page).toHaveURL(/\/$/);
  await page.goto("/announcements");
  await expect(page.getByText(title).locator("visible=true")).toBeVisible();
  await context.clearCookies();
  await login(page, other!.username, password);
  await expect(page).toHaveURL(/\/$/);
  const list = await (await page.request.get("/api/v1/announcements")).json() as { title: string }[];
  expect(list.some((a) => a.title === title)).toBe(false);
});
