// req: S1-T15, FR-AUTH-005 (see and end own sessions), API-AUTH-08/09 (/me, /me/sessions)
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { toast } from "sonner";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Me, SessionItem } from "@/lib/types";
import MePage from "./page";

const replace = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ replace, push: vi.fn(), back: vi.fn() }) }));

const ME: Me = {
  id: "7", username: "dara", displayName: "Dara", phone: null, email: "dara@school.kh", preferredLanguage: "en",
  mustChangePassword: false, permissions: [], roles: [],
};

const SESSIONS: SessionItem[] = [
  { id: "s1", deviceName: "Chrome on Windows", ipAddress: null, createdAt: "2026-11-01T08:00:00+07:00",
    lastUsedAt: "2026-11-05T08:00:00+07:00", current: true },
  { id: "s2", deviceName: "Galaxy A15", ipAddress: null, createdAt: "2026-10-20T08:00:00+07:00", lastUsedAt: null, current: false },
];

type Routes = Parameters<typeof routeFetch>[0];
const TELEGRAM: Routes[number] = ["GET", "/api/v1/me/telegram", () => json(200, { linked: false, linkedAt: null, botUsername: "sms_school_bot" })];
const routes = (extra: Routes = [], sessions: () => Response = () => json(200, SESSIONS)) => routeFetch([
  ["GET", "/api/v1/me", () => json(200, ME)],
  ["GET", "/api/v1/me/sessions", sessions],
  TELEGRAM,
  ...extra,
]);
const calls = (fetch: ReturnType<typeof routeFetch>, method: string) => fetch.mock.calls.filter(([, i]) => i?.method === method);

describe("My profile page", () => {
  beforeEach(() => {
    toast.dismiss();
    replace.mockReset();
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("renders nothing until /me is loaded, then the profile and the devices", async () => {
    routes();
    renderWithProviders(<MePage />);
    expect(screen.queryByRole("heading")).not.toBeInTheDocument();
    expect(screen.queryByLabelText("Username")).not.toBeInTheDocument();
    expect(await screen.findByRole("heading", { level: 1, name: "My profile" })).toBeInTheDocument();
    expect(screen.getByLabelText("Username")).toHaveValue("dara");
    expect(screen.getByLabelText("Email")).toHaveValue("dara@school.kh");
    expect(await screen.findByText("Chrome on Windows")).toBeInTheDocument();
    expect(screen.getByText("This device")).toBeInTheDocument();
    expect(screen.getByText("Since 01/11/2026 · 05/11/2026")).toBeInTheDocument();
    expect(screen.getByText("Since 20/10/2026")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Save" })).toBeDisabled();
  });

  it("shows the session dates with Khmer digits in Khmer", async () => {
    routes();
    renderWithProviders(<MePage />, "km");
    expect(await screen.findByText(/០១\/១១\/២០២៦/)).toBeInTheDocument();
  });

  it("shows an error when the devices cannot be loaded", async () => {
    routes([], () => json(500, { code: "INTERNAL_ERROR", detail: "Something went wrong." }));
    renderWithProviders(<MePage />);
    expect(await screen.findByText("Something went wrong.")).toBeInTheDocument();
  });

  it("checks the fields before saving", async () => {
    const fetch = routes();
    renderWithProviders(<MePage />);
    const ui = userEvent.setup();
    await ui.clear(await screen.findByLabelText("Name"));
    await ui.type(screen.getByLabelText("Phone"), "12");
    await ui.click(screen.getByRole("button", { name: "Save" }));
    expect(await screen.findByText("Please fill this in.")).toBeInTheDocument();
    expect(screen.getByText("This value is not valid.")).toBeInTheDocument();
    expect(calls(fetch, "PATCH")).toHaveLength(0);
  });

  it("saves only what changed, including the language", async () => {
    const fetch = routes([["PATCH", "/api/v1/me", (b) => json(200, { ...ME, ...(b as object) })]]);
    renderWithProviders(<MePage />);
    const ui = userEvent.setup();
    await ui.type(await screen.findByLabelText("Phone"), "០១២ ៣៤៥ ៦៧៨");
    await ui.click(screen.getByRole("combobox", { name: "Language" }));
    await ui.click(await screen.findByRole("option", { name: "ភាសាខ្មែរ" }));
    await ui.click(screen.getByRole("button", { name: "Save" }));
    expect(await screen.findByText("Saved.")).toBeInTheDocument();
    // unchanged name and email are not sent; Khmer digits become Western
    expect(JSON.parse(String(calls(fetch, "PATCH")[0][1]!.body))).toEqual({ phone: "012 345 678", preferredLanguage: "km" });
  });

  it("puts server field errors on the field", async () => {
    routes([["PATCH", "/api/v1/me", () => json(400, {
      code: "VALIDATION_FAILED", detail: "Check the fields.",
      errors: [{ field: "displayName", code: "TOO_LONG", message: "The name is too long." }],
    })]]);
    renderWithProviders(<MePage />);
    const ui = userEvent.setup();
    await ui.type(await screen.findByLabelText("Name"), " Sok");
    await ui.click(screen.getByRole("button", { name: "Save" }));
    expect(await screen.findByText("The name is too long.")).toBeInTheDocument();
  });

  it("ends another device's session after confirming", async () => {
    let sessions = SESSIONS;
    const fetch = routeFetch([
      ["GET", "/api/v1/me", () => json(200, ME)],
      ["GET", "/api/v1/me/sessions", () => json(200, sessions)],
      TELEGRAM,
      ["DELETE", "/api/v1/me/sessions/s2", () => { sessions = [SESSIONS[0]]; return json(204, null); }],
    ]);
    renderWithProviders(<MePage />);
    const ui = userEvent.setup();
    await screen.findByText("Galaxy A15");
    const buttons = screen.getAllByRole("button", { name: "Log out this device" });
    await ui.click(buttons[1]);
    const confirm = await screen.findByRole("alertdialog");
    expect(within(confirm).getByText("Log out this device: Galaxy A15?", { selector: "h2" })).toBeInTheDocument();
    await ui.click(within(confirm).getByRole("button", { name: "Yes" }));
    await waitFor(() => expect(screen.queryByText("Galaxy A15")).not.toBeInTheDocument());
    expect(calls(fetch, "DELETE")).toHaveLength(1);
    expect(replace).not.toHaveBeenCalled();
  });

  it("logs out and goes to the login page when ending the current session", async () => {
    const fetch = routes([["POST", "/api/v1/auth/logout", () => json(204, null)]]);
    renderWithProviders(<MePage />);
    const ui = userEvent.setup();
    await screen.findByText("Chrome on Windows");
    await ui.click(screen.getAllByRole("button", { name: "Log out this device" })[0]);
    await ui.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Yes" }));
    await waitFor(() => expect(replace).toHaveBeenCalledWith("/login"));
    expect(calls(fetch, "POST")).toHaveLength(1);
    expect(calls(fetch, "DELETE")).toHaveLength(0);
  });

  it("shows a failed session end as a toast", async () => {
    routes([["DELETE", "/api/v1/me/sessions/s2", () => json(404, { code: "NOT_FOUND", detail: "This session has already ended." })]]);
    renderWithProviders(<MePage />);
    const ui = userEvent.setup();
    await screen.findByText("Galaxy A15");
    await ui.click(screen.getAllByRole("button", { name: "Log out this device" })[1]);
    await ui.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Yes" }));
    expect(await screen.findByText("This session has already ended.")).toBeInTheDocument();
  });
});
