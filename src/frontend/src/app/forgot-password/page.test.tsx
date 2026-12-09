// req: S6-T10, FR-AUTH-006 — reset a password with a code sent by Telegram (public page, two steps)
import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import ForgotPasswordPage from "./page";

const REQUEST = "/api/v1/auth/password-reset/request";
const CONFIRM = "/api/v1/auth/password-reset/confirm";
const SENT = { message: "If the account has Telegram linked, a code was sent." };

const bodies = (fetch: ReturnType<typeof routeFetch>, url: string) =>
  fetch.mock.calls.filter(([u, i]) => u === url && i?.method === "POST").map(([, i]) => JSON.parse(String(i!.body)));

describe("Forgot password page", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("asks for a code, then sets the new password with a code typed in Khmer digits", async () => {
    const fetch = routeFetch([
      ["POST", REQUEST, () => json(202, SENT)],
      ["POST", CONFIRM, () => new Response(null, { status: 204 })],
    ]);
    renderWithProviders(<ForgotPasswordPage />);
    const ui = userEvent.setup();
    expect(screen.getByRole("link", { name: "Back to login" })).toHaveAttribute("href", "/login");
    await ui.type(screen.getByLabelText("Username"), " parent1 ");
    await ui.click(screen.getByRole("button", { name: "Send code" }));

    expect(await screen.findByText(SENT.message)).toBeInTheDocument();
    await ui.type(screen.getByLabelText("Code from Telegram"), "៤៨២៩១៥");
    await ui.type(screen.getByLabelText("New password"), "new-pass-1");
    await ui.type(screen.getByLabelText("Repeat the new password"), "new-pass-1");
    await ui.click(screen.getByRole("button", { name: "Set new password" }));

    expect(await screen.findByText(/Your password was changed/)).toBeInTheDocument();
    expect(bodies(fetch, REQUEST)).toEqual([{ username: "parent1" }]);
    expect(bodies(fetch, CONFIRM)).toEqual([{ username: "parent1", code: "482915", newPassword: "new-pass-1" }]);
  });

  it("checks the code and both passwords before sending", async () => {
    const fetch = routeFetch([["POST", REQUEST, () => json(202, SENT)]]);
    renderWithProviders(<ForgotPasswordPage />);
    const ui = userEvent.setup();
    await ui.type(screen.getByLabelText("Username"), "parent1");
    await ui.click(screen.getByRole("button", { name: "Send code" }));
    await ui.type(await screen.findByLabelText("Code from Telegram"), "12");
    await ui.type(screen.getByLabelText("New password"), "short");
    await ui.type(screen.getByLabelText("Repeat the new password"), "other");
    await ui.click(screen.getByRole("button", { name: "Set new password" }));
    expect(await screen.findByText("At least 8 characters")).toBeInTheDocument();
    expect(screen.getByText("The two passwords are not the same")).toBeInTheDocument();
    expect(bodies(fetch, CONFIRM)).toHaveLength(0);
  });

  it("shows a wrong code above the form and lets the user ask for a new one", async () => {
    routeFetch([
      ["POST", REQUEST, () => json(202, SENT)],
      ["POST", CONFIRM, () => json(400, { code: "INVALID_CODE", detail: "The code is wrong or too old." })],
    ]);
    renderWithProviders(<ForgotPasswordPage />);
    const ui = userEvent.setup();
    await ui.type(screen.getByLabelText("Username"), "parent1");
    await ui.click(screen.getByRole("button", { name: "Send code" }));
    await ui.type(await screen.findByLabelText("Code from Telegram"), "111111");
    await ui.type(screen.getByLabelText("New password"), "new-pass-1");
    await ui.type(screen.getByLabelText("Repeat the new password"), "new-pass-1");
    await ui.click(screen.getByRole("button", { name: "Set new password" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("The code is wrong or too old.");
    expect(screen.getByLabelText("New password")).toHaveValue("");

    await ui.click(screen.getByRole("button", { name: "Send a new code" }));
    expect(await screen.findByLabelText("Username")).toBeInTheDocument();
  });

  it("shows the rate limit message when asked too often", async () => {
    routeFetch([["POST", REQUEST, () => json(429, { code: "RATE_LIMITED", detail: "Too many tries. Wait a little." })]]);
    renderWithProviders(<ForgotPasswordPage />);
    const ui = userEvent.setup();
    await ui.type(screen.getByLabelText("Username"), "parent1");
    await ui.click(screen.getByRole("button", { name: "Send code" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Too many tries. Wait a little.");
  });

  it("is written in Khmer on Khmer screens", () => {
    routeFetch([]);
    renderWithProviders(<ForgotPasswordPage />, "km");
    expect(screen.getByRole("button", { name: "ផ្ញើលេខកូដ" })).toBeInTheDocument();
    expect(screen.getByText(/លេខកូដ ៦ ខ្ទង់/)).toBeInTheDocument();
  });
});
