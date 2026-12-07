// req: S1-T14, FR-AUTH-003, BR-054 (forced first-login change), API-AUTH-05
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { toast } from "sonner";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Me } from "@/lib/types";
import ChangePasswordPage from "./page";

const replace = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ replace, push: vi.fn(), back: vi.fn() }) }));

const ME: Me = {
  id: "7", username: "dara", displayName: "Dara", phone: null, email: null, preferredLanguage: "en",
  mustChangePassword: true, permissions: [], roles: [],
};

type Routes = Parameters<typeof routeFetch>[0];
const routes = (extra: Routes = []) => routeFetch([["GET", "/api/v1/me", () => json(200, ME)], ...extra]);
const posts = (fetch: ReturnType<typeof routeFetch>) => fetch.mock.calls.filter(([, i]) => i?.method === "POST");

async function fill(current: string, next: string, again: string) {
  const ui = userEvent.setup();
  if (current) await ui.type(screen.getByLabelText("Current password"), current);
  if (next) await ui.type(screen.getByLabelText("New password"), next);
  if (again) await ui.type(screen.getByLabelText("Repeat new password"), again);
  await waitFor(() => expect(screen.getByRole("button", { name: "Change password" })).toBeEnabled());
  await ui.click(screen.getByRole("button", { name: "Change password" }));
}

describe("Change password page", () => {
  beforeEach(() => {
    toast.dismiss();
    replace.mockReset();
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("shows the password rule and checks the fields before sending", async () => {
    const fetch = routes();
    renderWithProviders(<ChangePasswordPage />);
    expect(screen.getByText("At least 8 characters.")).toBeInTheDocument();
    await fill("", "short", "other");
    expect(await screen.findByText("At least 8 characters.")).toBeInTheDocument();
    expect(screen.getByLabelText("Current password")).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByLabelText("New password")).toHaveAttribute("aria-invalid", "true");
    expect(posts(fetch)).toHaveLength(0);
  });

  it("refuses two different new passwords", async () => {
    const fetch = routes();
    renderWithProviders(<ChangePasswordPage />);
    await fill("old-secret", "new-secret-1", "new-secret-2");
    expect(await screen.findByText("The two new passwords are different.")).toBeInTheDocument();
    expect(posts(fetch)).toHaveLength(0);
  });

  it("changes the password, then goes home", async () => {
    const fetch = routes([["POST", "/api/v1/auth/change-password", () => json(200, { ...ME, mustChangePassword: false })]]);
    renderWithProviders(<ChangePasswordPage />);
    await fill("old-secret", "new-secret-1", "new-secret-1");
    await waitFor(() => expect(replace).toHaveBeenCalledWith("/"));
    expect(await screen.findByText("Your password has been changed.")).toBeInTheDocument();
    // the repeat is checked here only; the server gets the two passwords it needs
    expect(JSON.parse(String(posts(fetch)[0][1]!.body))).toEqual({ currentPassword: "old-secret", newPassword: "new-secret-1" });
  });

  it("puts a wrong current password on its field", async () => {
    routes([["POST", "/api/v1/auth/change-password", () => json(400, {
      code: "VALIDATION_FAILED", detail: "Check the fields.",
      errors: [{ field: "currentPassword", code: "WRONG_PASSWORD", message: "The current password is wrong." }],
    })]]);
    renderWithProviders(<ChangePasswordPage />);
    await fill("bad-secret", "new-secret-1", "new-secret-1");
    expect(await screen.findByText("The current password is wrong.")).toBeInTheDocument();
    expect(replace).not.toHaveBeenCalled();
  });

  it("shows other refusals as a toast", async () => {
    routes([["POST", "/api/v1/auth/change-password", () =>
      json(400, { code: "PASSWORD_REUSED", detail: "Choose a password you have not used before." })]]);
    renderWithProviders(<ChangePasswordPage />);
    await fill("old-secret", "old-secret", "old-secret");
    expect(await screen.findByText("Choose a password you have not used before.")).toBeInTheDocument();
    expect(screen.getByText("Code: PASSWORD_REUSED")).toBeInTheDocument();
  });

  it("shows the rule with Khmer digits in Khmer", async () => {
    routes();
    renderWithProviders(<ChangePasswordPage />, "km");
    expect(await screen.findByText(/៨/)).toBeInTheDocument();
  });
});
