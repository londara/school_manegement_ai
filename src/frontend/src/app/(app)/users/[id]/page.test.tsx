// req: S1-T15, FR-AUTH-006/007, API-USR-02 (details), -04 (edit with version), -05/-06 (roles),
//      -07 (reset password), -08 (unlock), -09 (log out everywhere)
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { toast } from "sonner";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { RoleItem, UserDetail } from "@/lib/types";
import UserPage from "./page";

vi.mock("next/navigation", () => ({
  useParams: () => ({ id: "42" }),
  useRouter: () => ({ replace: vi.fn(), push: vi.fn(), back: vi.fn() }),
}));

const USER: UserDetail = {
  id: "42", username: "sok.dara", displayName: "Sok Dara", phone: "012345678", email: null, preferredLanguage: "km",
  active: true, locked: true, mustChangePassword: true, lastLoginAt: "2026-11-03T09:00:00+07:00", version: 7,
  roles: [{ userRoleId: "300", roleCode: "TEACHER", scopeType: "SCHOOL", scopeId: "15" }],
};

const ROLES: RoleItem[] = [
  { id: "1", code: "SUPER_ADMIN", nameKh: "អ្នកគ្រប់គ្រងកំពូល", nameEn: "Super admin", scopeType: "SYSTEM", rank: 1, permissions: [] },
  { id: "2", code: "TEACHER", nameKh: "គ្រូ", nameEn: "Teacher", scopeType: "SCHOOL", rank: 5, permissions: [] },
  { id: "3", code: "PROVINCE_OFFICER", nameKh: "មន្ត្រីខេត្ត", nameEn: "Province officer", scopeType: "PROVINCE", rank: 3, permissions: [] },
];

type Routes = Parameters<typeof routeFetch>[0];
const routes = (extra: Routes = [], user: UserDetail = USER) => routeFetch([
  ["GET", "/api/v1/users/42", () => json(200, user)],
  ["GET", "/api/v1/roles", () => json(200, ROLES)],
  ["GET", "/api/v1/provinces", () => json(200, [{ id: "12", parentId: null, code: "12", nameKh: "ភ្នំពេញ", nameEn: "Phnom Penh" }])],
  ...extra,
]);

const calls = (fetch: ReturnType<typeof routeFetch>, method: string) => fetch.mock.calls.filter(([, i]) => i?.method === method);

describe("User page", () => {
  beforeEach(() => {
    toast.dismiss(); // toasts live in a module store; do not carry them into the next test
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("shows the user's profile, status badges and roles", async () => {
    routes();
    renderWithProviders(<UserPage />);
    expect(await screen.findByRole("heading", { level: 1, name: "Sok Dara" })).toBeInTheDocument();
    expect(screen.getByLabelText("Username")).toHaveValue("sok.dara");
    expect(screen.getByLabelText("Username")).toBeDisabled();
    expect(screen.getByLabelText("Phone")).toHaveValue("012345678");
    expect(screen.getByText("Locked")).toBeInTheDocument();
    expect(screen.getByText("Must change password")).toBeInTheDocument();
    expect(screen.getByText(/Last login: 03\/11\/2026/)).toBeInTheDocument();
    expect(await screen.findByText("Teacher")).toBeInTheDocument();
    expect(screen.getByText("School 15")).toBeInTheDocument();
    // nothing changed yet: save and cancel are off
    expect(screen.getByRole("button", { name: "Save" })).toBeDisabled();
    expect(screen.getByRole("button", { name: "Cancel" })).toBeDisabled();
  });

  it("shows Khmer digits in the Khmer screen", async () => {
    routes();
    renderWithProviders(<UserPage />, "km");
    expect(await screen.findByText("គ្រូ")).toBeInTheDocument();
    expect(screen.getByText(/០៣\/១១\/២០២៦/)).toBeInTheDocument();
    expect(screen.getByText(/១៥/)).toBeInTheDocument();
  });

  it("shows the server message when the user cannot be loaded", async () => {
    routeFetch([
      ["GET", "/api/v1/users/42", () => json(404, { code: "NOT_FOUND", detail: "This user does not exist." })],
    ]);
    renderWithProviders(<UserPage />);
    expect(await screen.findByText("This user does not exist.")).toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 1, name: "Users" })).toBeInTheDocument();
  });

  it("checks the fields before saving", async () => {
    const fetch = routes();
    renderWithProviders(<UserPage />);
    const ui = userEvent.setup();
    await ui.clear(await screen.findByLabelText("Name"));
    await ui.clear(screen.getByLabelText("Phone"));
    await ui.type(screen.getByLabelText("Phone"), "abc");
    await ui.type(screen.getByLabelText("Email"), "not-an-email");
    await ui.click(screen.getByRole("button", { name: "Save" }));
    expect(await screen.findByText("Please fill this in.")).toBeInTheDocument();
    expect(screen.getAllByText("This value is not valid.")).toHaveLength(2);
    expect(calls(fetch, "PATCH")).toHaveLength(0);
  });

  it("sends only the changed fields with the version (Khmer digits become Western)", async () => {
    const fetch = routes([
      ["PATCH", "/api/v1/users/42", (b) => json(200, { ...USER, displayName: "Sok Dara 2", phone: "098765432", active: false, version: 8, ...(b as object) })],
    ]);
    renderWithProviders(<UserPage />);
    const ui = userEvent.setup();
    const name = await screen.findByLabelText("Name");
    await ui.clear(name);
    await ui.type(name, "Sok Dara 2");
    await ui.clear(screen.getByLabelText("Phone"));
    await ui.type(screen.getByLabelText("Phone"), "០៩៨៧៦៥៤៣២");
    await ui.click(screen.getByRole("switch", { name: "Active" }));
    await ui.click(screen.getByRole("button", { name: "Save" }));

    expect(await screen.findByText("Saved.")).toBeInTheDocument();
    expect(JSON.parse(String(calls(fetch, "PATCH")[0][1]!.body)))
      .toEqual({ version: 7, displayName: "Sok Dara 2", phone: "098765432", isActive: false });
    expect(await screen.findByRole("heading", { level: 1, name: "Sok Dara 2" })).toBeInTheDocument();
  });

  it("cancel puts back the loaded values", async () => {
    routes();
    renderWithProviders(<UserPage />);
    const ui = userEvent.setup();
    await ui.type(await screen.findByLabelText("Email"), "a@b.kh");
    await ui.click(screen.getByRole("button", { name: "Cancel" }));
    expect(screen.getByLabelText("Email")).toHaveValue("");
    expect(screen.getByRole("button", { name: "Save" })).toBeDisabled();
  });

  it("puts server field errors on the fields", async () => {
    routes([["PATCH", "/api/v1/users/42", () => json(400, {
      code: "VALIDATION_FAILED", detail: "Check the fields.",
      errors: [{ field: "email", code: "EMAIL_TAKEN", message: "This email is already used." }],
    })]]);
    renderWithProviders(<UserPage />);
    const ui = userEvent.setup();
    await ui.type(await screen.findByLabelText("Email"), "used@school.kh");
    await ui.click(screen.getByRole("button", { name: "Save" }));
    expect(await screen.findByText("This email is already used.")).toBeInTheDocument();
    expect(screen.getByLabelText("Email")).toHaveAttribute("aria-invalid", "true");
  });

  it("on VERSION_CONFLICT shows the message and reloads the user", async () => {
    const fetch = routes([["PATCH", "/api/v1/users/42", () =>
      json(409, { code: "VERSION_CONFLICT", detail: "Someone else changed this user." })]]);
    renderWithProviders(<UserPage />);
    const ui = userEvent.setup();
    await ui.type(await screen.findByLabelText("Email"), "a@b.kh");
    await ui.click(screen.getByRole("button", { name: "Save" }));
    expect(await screen.findByText("Someone else changed this user.")).toBeInTheDocument();
    await waitFor(() => expect(fetch.mock.calls.filter(([u, i]) => u === "/api/v1/users/42" && i?.method === "GET").length).toBeGreaterThanOrEqual(2));
  });

  it("resets the password only after confirming and shows the temporary password once", async () => {
    const fetch = routes([["POST", "/api/v1/users/42/reset-password", () =>
      json(200, { user: { ...USER, mustChangePassword: true, version: 8 }, temporaryPassword: "Tmp-4k9Q" })]]);
    renderWithProviders(<UserPage />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Reset password" }));
    const confirm = await screen.findByRole("alertdialog");
    expect(within(confirm).getByText("Reset the password of Sok Dara? All their devices will be logged out.", { selector: "h2" }))
      .toBeInTheDocument();
    await ui.click(within(confirm).getByRole("button", { name: "No" }));
    expect(calls(fetch, "POST")).toHaveLength(0);

    await ui.click(screen.getByRole("button", { name: "Reset password" }));
    await ui.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Yes" }));
    expect(await screen.findByTestId("temp-password")).toHaveTextContent("Tmp-4k9Q");
    await ui.click(screen.getByText("Close", { selector: "button" }));
    await waitFor(() => expect(screen.queryByTestId("temp-password")).not.toBeInTheDocument());
  });

  it("unlocks a locked account", async () => {
    const fetch = routes([["POST", "/api/v1/users/42/unlock", () => json(200, { ...USER, locked: false, version: 8 })]]);
    renderWithProviders(<UserPage />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Unlock" }));
    expect(await screen.findByText("Done.")).toBeInTheDocument();
    expect(calls(fetch, "POST")).toHaveLength(1);
    await waitFor(() => expect(screen.queryByRole("button", { name: "Unlock" })).not.toBeInTheDocument());
    expect(screen.queryByText("Locked")).not.toBeInTheDocument();
  });

  it("has no unlock button for an account that is not locked", async () => {
    routes([], { ...USER, locked: false, mustChangePassword: false, lastLoginAt: null });
    renderWithProviders(<UserPage />);
    await screen.findByRole("heading", { level: 1, name: "Sok Dara" });
    expect(screen.queryByRole("button", { name: "Unlock" })).not.toBeInTheDocument();
    expect(screen.queryByText(/Last login/)).not.toBeInTheDocument();
  });

  it("logs the user out everywhere after confirming, and shows a failure as a toast", async () => {
    let fail = false;
    const fetch = routes([["POST", "/api/v1/users/42/logout-all", () =>
      fail ? json(403, { code: "FORBIDDEN", detail: "You may not do this." }) : json(204, null)]]);
    renderWithProviders(<UserPage />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Log out on all devices" }));
    const confirm = await screen.findByRole("alertdialog");
    expect(within(confirm).getByText("Log out Sok Dara on all devices?", { selector: "h2" })).toBeInTheDocument();
    await ui.click(within(confirm).getByRole("button", { name: "Yes" }));
    expect(await screen.findByText("Done.")).toBeInTheDocument();
    expect(calls(fetch, "POST")).toHaveLength(1);

    fail = true;
    await ui.click(screen.getByRole("button", { name: "Log out on all devices" }));
    await ui.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Yes" }));
    expect(await screen.findByText("You may not do this.")).toBeInTheDocument();
    expect(screen.getByText("Code: FORBIDDEN")).toBeInTheDocument();
  });

  it("shows unlock and reset failures as toasts", async () => {
    routes([
      ["POST", "/api/v1/users/42/unlock", () => json(409, { code: "NOT_LOCKED", detail: "The account is not locked." })],
      ["POST", "/api/v1/users/42/reset-password", () => json(403, { code: "FORBIDDEN", detail: "Not allowed." })],
    ]);
    renderWithProviders(<UserPage />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Unlock" }));
    expect(await screen.findByText("The account is not locked.")).toBeInTheDocument();
    await ui.click(screen.getByRole("button", { name: "Reset password" }));
    await ui.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Yes" }));
    expect(await screen.findByText("Not allowed.")).toBeInTheDocument();
    expect(screen.queryByTestId("temp-password")).not.toBeInTheDocument();
  });

  it("removes a role after confirming", async () => {
    let user = USER;
    const fetch = routeFetch([
      ["GET", "/api/v1/users/42", () => json(200, user)],
      ["GET", "/api/v1/roles", () => json(200, ROLES)],
      ["DELETE", "/api/v1/users/42/roles/300", () => { user = { ...USER, roles: [] }; return json(204, null); }],
    ]);
    renderWithProviders(<UserPage />);
    const ui = userEvent.setup();
    await screen.findByText("Teacher");
    await ui.click(screen.getByRole("button", { name: "Remove" }));
    const confirm = await screen.findByRole("alertdialog");
    expect(within(confirm).getByText("Remove: Teacher?", { selector: "h2" })).toBeInTheDocument();
    await ui.click(within(confirm).getByRole("button", { name: "Yes" }));
    expect(await screen.findByText("Nothing found.")).toBeInTheDocument();
    expect(calls(fetch, "DELETE")).toHaveLength(1);
  });

  it("adds a role with the scope it needs", async () => {
    const fetch = routes([
      ["GET", "/api/v1/provinces/12/districts", () => json(200, [])],
      ["POST", "/api/v1/users/42/roles", () => json(200, {
        ...USER, roles: [...USER.roles, { userRoleId: "301", roleCode: "PROVINCE_OFFICER", scopeType: "PROVINCE", scopeId: "12" }],
      })],
    ]);
    renderWithProviders(<UserPage />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Add role" }));
    const dialog = await screen.findByRole("dialog");

    // nothing chosen: the role is required and nothing is sent
    await ui.click(within(dialog).getByRole("button", { name: "Save" }));
    expect(await within(dialog).findByText("Please fill this in.")).toBeInTheDocument();

    await ui.click(within(dialog).getByRole("combobox", { name: "Role" }));
    expect(screen.queryByRole("option", { name: "Super admin" })).not.toBeInTheDocument();
    await ui.click(await screen.findByRole("option", { name: "Province officer" }));
    // a province role needs a province
    await ui.click(within(dialog).getByRole("button", { name: "Save" }));
    expect(await within(dialog).findByText("Please fill this in.")).toBeInTheDocument();
    expect(calls(fetch, "POST")).toHaveLength(0);

    await ui.click(within(dialog).getByRole("combobox", { name: "Province" }));
    await ui.click(await screen.findByRole("option", { name: "Phnom Penh" }));
    await ui.click(within(dialog).getByRole("button", { name: "Save" }));

    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(JSON.parse(String(calls(fetch, "POST")[0][1]!.body))).toEqual({ roleCode: "PROVINCE_OFFICER", provinceId: "12" });
    expect(await screen.findByText("Province 12")).toBeInTheDocument();
    expect(screen.getByText("Saved.")).toBeInTheDocument();
  });

  it("keeps the add-role dialog open when the server refuses", async () => {
    routes([["POST", "/api/v1/users/42/roles", () =>
      json(409, { code: "ROLE_ALREADY_ASSIGNED", detail: "The user already has this role." })]], { ...USER, roles: [] });
    renderWithProviders(<UserPage />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Add role" }));
    const dialog = await screen.findByRole("dialog");
    await ui.click(within(dialog).getByRole("combobox", { name: "Role" }));
    await ui.click(await screen.findByRole("option", { name: "Province officer" }));
    await ui.click(within(dialog).getByRole("combobox", { name: "Province" }));
    await ui.click(await screen.findByRole("option", { name: "Phnom Penh" }));
    await ui.click(within(dialog).getByRole("button", { name: "Save" }));
    expect(await screen.findByText("The user already has this role.")).toBeInTheDocument();
    expect(screen.getByRole("dialog")).toBeInTheDocument();
    await ui.click(within(dialog).getByRole("button", { name: "Cancel" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
  });
});
