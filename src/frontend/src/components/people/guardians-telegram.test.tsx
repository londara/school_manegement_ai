// req: S6-T09, API-STU-10 (parent login), FR-PAR-001 / UC-006 step 1 (Telegram link code slip)
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Guardian } from "@/lib/types";
import { GuardiansPanel } from "./guardians-panel";

const MOTHER: Guardian = {
  id: "33", nameKh: "ចាន់ ស្រីមុំ", nameLatin: null, gender: "F", phone: null, occupation: null,
  relationship: "MOTHER", primary: true, hasLogin: false, version: 1,
};
const LIST = "/api/v1/students/55/guardians";
// 14:35 local time, whatever the test machine's time zone
const EXPIRES = new Date(2026, 11, 9, 14, 35).toISOString();
const CODE = { code: "48291537", expiresAt: EXPIRES, botUsername: "sms_school_bot", link: "https://t.me/sms_school_bot?start=48291537" };

describe("GuardiansPanel parent login and Telegram code", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("creates a parent login and shows the temporary password once", async () => {
    let hasLogin = false;
    const fetch = routeFetch([
      ["GET", LIST, () => json(200, [{ ...MOTHER, hasLogin }])],
      ["POST", "/api/v1/guardians/33/account", () => {
        hasLogin = true;
        return json(201, { userId: "90", username: "p.chan", temporaryPassword: "Xy7-k2Qp" });
      }],
    ]);
    renderWithProviders(<GuardiansPanel studentId="55" canEdit />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Create parent login" }));

    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByTestId("temp-password")).toHaveTextContent("Xy7-k2Qp");
    expect(screen.getByText("Parent login p.chan created")).toBeInTheDocument();
    await ui.click(within(dialog).getAllByRole("button", { name: "Close" })[0]);
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    // the list is read again: the guardian now has a login, so the Telegram code button replaces "create"
    expect(await screen.findByRole("button", { name: "Telegram code" })).toBeInTheDocument();
    expect(fetch.mock.calls.filter(([u]) => String(u).startsWith(LIST)).length).toBeGreaterThan(1);
  });

  it("shows a printable Telegram code slip with the bot and the time it stops working", async () => {
    routeFetch([
      ["GET", LIST, () => json(200, [{ ...MOTHER, hasLogin: true }])],
      ["POST", "/api/v1/guardians/33/telegram-link-code", () => json(201, CODE)],
    ]);
    renderWithProviders(<GuardiansPanel studentId="55" canEdit />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Telegram code" }));

    const dialog = await screen.findByRole("dialog", { name: "Telegram link code" });
    expect(within(dialog).getByTestId("link-code")).toHaveTextContent("48291537");
    expect(within(dialog).getByText("Valid until 14:35")).toBeInTheDocument();
    expect(within(dialog).getByText("Open Telegram and find the bot @sms_school_bot.")).toBeInTheDocument();
    expect(within(dialog).getByText(/Give this code to ចាន់ ស្រីមុំ/)).toBeInTheDocument();
    expect(within(dialog).getByRole("link", { name: "Open the bot" })).toHaveAttribute("href", CODE.link);
    expect(within(dialog).getByRole("button", { name: "Print" })).toBeInTheDocument();
  });

  it("writes the slip in Khmer with Khmer digits for the time", async () => {
    routeFetch([
      ["GET", LIST, () => json(200, [{ ...MOTHER, hasLogin: true }])],
      ["POST", "/api/v1/guardians/33/telegram-link-code", () => json(201, CODE)],
    ]);
    renderWithProviders(<GuardiansPanel studentId="55" canEdit />, "km");
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "លេខកូដ Telegram" }));
    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText(/១៤:៣៥/)).toBeInTheDocument();
    // the code itself stays in Western digits: it is what the parent types to the bot
    expect(within(dialog).getByTestId("link-code")).toHaveTextContent("48291537");
  });

  it("shows the server's reason when the code cannot be made", async () => {
    routeFetch([
      ["GET", LIST, () => json(200, [{ ...MOTHER, hasLogin: true }])],
      ["POST", "/api/v1/guardians/33/telegram-link-code", () => json(404, { code: "NOT_FOUND", detail: "Not found." })],
    ]);
    renderWithProviders(<GuardiansPanel studentId="55" canEdit />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Telegram code" }));
    expect(await screen.findByText("Not found.")).toBeInTheDocument();
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("asks before a new code moves a parent who already uses Telegram, then sends replace=true", async () => {
    let calls = 0;
    const fetch = routeFetch([
      ["GET", LIST, () => json(200, [{ ...MOTHER, hasLogin: true }])],
      ["POST", "/api/v1/guardians/33/telegram-link-code", () => (++calls === 1
        ? json(409, { code: "TELEGRAM_ALREADY_LINKED", detail: "Already linked." })
        : json(201, CODE))],
    ]);
    renderWithProviders(<GuardiansPanel studentId="55" canEdit />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Telegram code" }));

    const ask = await screen.findByRole("alertdialog", { name: "ចាន់ ស្រីមុំ already uses Telegram. Make a new code?" });
    expect(screen.queryByText("Already linked.")).not.toBeInTheDocument();
    await ui.click(within(ask).getByRole("button", { name: "Yes" }));

    const slip = await screen.findByRole("dialog", { name: "Telegram link code" });
    expect(within(slip).getByTestId("link-code")).toHaveTextContent("48291537");
    const posts = fetch.mock.calls.map(([u]) => String(u)).filter((u) => u.includes("telegram-link-code"));
    expect(posts).toHaveLength(2);
    expect(posts[0]).not.toContain("replace=true");
    expect(posts[1]).toContain("replace=true");
  });

  it("makes no code when the staff member says no", async () => {
    const fetch = routeFetch([
      ["GET", LIST, () => json(200, [{ ...MOTHER, hasLogin: true }])],
      ["POST", "/api/v1/guardians/33/telegram-link-code",
        () => json(409, { code: "TELEGRAM_ALREADY_LINKED", detail: "Already linked." })],
    ]);
    renderWithProviders(<GuardiansPanel studentId="55" canEdit />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Telegram code" }));
    await ui.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "No" }));
    await waitFor(() => expect(screen.queryByRole("alertdialog")).not.toBeInTheDocument());
    expect(fetch.mock.calls.filter(([u]) => String(u).includes("telegram-link-code"))).toHaveLength(1);
  });

  it("hides both buttons from readers", async () => {
    routeFetch([["GET", LIST, () => json(200, [MOTHER, { ...MOTHER, id: "34", hasLogin: true }])]]);
    renderWithProviders(<GuardiansPanel studentId="55" canEdit={false} />);
    await screen.findAllByText("ចាន់ ស្រីមុំ");
    expect(screen.queryByRole("button", { name: "Create parent login" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Telegram code" })).not.toBeInTheDocument();
  });
});
