// req: S1-T15, FR-AUTH-006 (create user + one-time temporary password), API-USR-03
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { toast } from "sonner";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { RoleItem, UserDetail } from "@/lib/types";
import { meWith, page } from "../../fixtures";
import NewUserPage from "./page";

const replace = vi.fn();
const back = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ replace, push: vi.fn(), back }) }));

const ROLES: RoleItem[] = [
  { id: "2", code: "TEACHER", nameKh: "គ្រូ", nameEn: "Teacher", scopeType: "SCHOOL", rank: 5, permissions: [] },
  { id: "4", code: "DISTRICT_OFFICER", nameKh: "មន្ត្រីស្រុក", nameEn: "District officer", scopeType: "DISTRICT", rank: 4, permissions: [] },
];

const CREATED: UserDetail = {
  id: "88", username: "keo.sothea", displayName: "Keo Sothea", phone: null, email: null, preferredLanguage: "km",
  active: true, locked: false, mustChangePassword: true, lastLoginAt: null, version: 0, roles: [],
};

type Routes = Parameters<typeof routeFetch>[0];
const routes = (extra: Routes = []) => routeFetch([
  ["GET", "/api/v1/me", () => json(200, meWith(["USER_MANAGE"]))],
  ["GET", "/api/v1/roles", () => json(200, ROLES)],
  ["GET", "/api/v1/schools", () => json(200, page([{ id: "1", emisCode: "120101", nameKh: "សាលា ក", nameEn: "School A", districtId: "101", provinceId: "12", active: true }]))],
  ["GET", "/api/v1/provinces", () => json(200, [{ id: "12", parentId: null, code: "12", nameKh: "ភ្នំពេញ", nameEn: "Phnom Penh" }])],
  ["GET", "/api/v1/provinces/12/districts", () => json(200, [{ id: "101", parentId: "12", code: "1201", nameKh: "ដូនពេញ", nameEn: "Doun Penh" }])],
  ...extra,
]);
const posts = (fetch: ReturnType<typeof routeFetch>) => fetch.mock.calls.filter(([, i]) => i?.method === "POST");

async function fillBasics(ui: ReturnType<typeof userEvent.setup>, username = "keo.sothea") {
  await ui.type(screen.getByLabelText("Username"), username);
  await ui.type(screen.getByLabelText("Name"), "Keo Sothea");
}

async function chooseRole(ui: ReturnType<typeof userEvent.setup>, name: string) {
  await ui.click(screen.getByRole("combobox", { name: "Role" }));
  await ui.click(await screen.findByRole("option", { name }));
}

describe("New user page", () => {
  beforeEach(() => {
    toast.dismiss();
    replace.mockReset();
    back.mockReset();
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("checks the fields and the role before sending", async () => {
    const fetch = routes();
    renderWithProviders(<NewUserPage />);
    const ui = userEvent.setup();
    await ui.type(screen.getByLabelText("Username"), "a b");
    await ui.type(screen.getByLabelText("Email"), "nope");
    await ui.click(screen.getByRole("button", { name: "Create" }));
    expect(await screen.findAllByText("This value is not valid.")).toHaveLength(2);
    expect(screen.getAllByText("Please fill this in.")).toHaveLength(2); // name + role
    expect(posts(fetch)).toHaveLength(0);
  });

  it("needs the scope of the chosen role (district role → province and district)", async () => {
    const fetch = routes();
    renderWithProviders(<NewUserPage />);
    const ui = userEvent.setup();
    await fillBasics(ui);
    await chooseRole(ui, "District officer");
    await ui.click(screen.getByRole("button", { name: "Create" }));
    expect(await screen.findByText("Please fill this in.")).toBeInTheDocument();
    expect(screen.getByRole("combobox", { name: "District" })).toBeDisabled();
    await ui.click(screen.getByRole("combobox", { name: "Province" }));
    await ui.click(await screen.findByRole("option", { name: "Phnom Penh" }));
    await ui.click(screen.getByRole("button", { name: "Create" }));
    expect(await screen.findByText("Please fill this in.")).toBeInTheDocument(); // district still missing
    expect(posts(fetch)).toHaveLength(0);
  });

  it("creates the user with the caller's school, shows the temporary password once, then opens the user", async () => {
    const fetch = routes([["POST", "/api/v1/users", () => json(201, { user: CREATED, temporaryPassword: "Tmp-7Hq2" })]]);
    renderWithProviders(<NewUserPage />);
    const ui = userEvent.setup();
    // wait until /me is loaded before the form starts (the school default comes from it)
    await screen.findByRole("combobox", { name: "Role" });
    await fillBasics(ui, " keo.sothea ");
    await ui.type(screen.getByLabelText("Phone"), "០១២៣៤៥៦៧៨");
    await ui.click(screen.getByRole("combobox", { name: "Language" }));
    await ui.click(await screen.findByRole("option", { name: "English" }));
    await chooseRole(ui, "Teacher");
    await ui.click(screen.getByRole("combobox", { name: "School" }));
    await ui.click(await screen.findByRole("option", { name: /សាលា ក/ }));
    await ui.click(screen.getByRole("button", { name: "Create" }));

    expect(await screen.findByTestId("temp-password")).toHaveTextContent("Tmp-7Hq2");
    const [, init] = posts(fetch)[0];
    expect(JSON.parse(String(init!.body))).toEqual({
      username: "keo.sothea", displayName: "Keo Sothea", phone: "012345678", preferredLanguage: "en",
      role: { roleCode: "TEACHER", schoolId: "1" },
    });
    expect((init!.headers as Record<string, string>)["Idempotency-Key"]).toBeTruthy();
    expect(screen.getByRole("button", { name: "Create", hidden: true })).toBeDisabled(); // behind the dialog

    await ui.click(screen.getByText("Close", { selector: "button" }));
    await waitFor(() => expect(replace).toHaveBeenCalledWith("/users/88"));
  });

  it("puts USERNAME_TAKEN on the username field", async () => {
    routes([["POST", "/api/v1/users", () => json(409, {
      code: "VALIDATION_FAILED", detail: "Check the fields.",
      errors: [{ field: "username", code: "USERNAME_TAKEN", message: "This username is taken." }],
    })]]);
    renderWithProviders(<NewUserPage />);
    const ui = userEvent.setup();
    await fillBasics(ui);
    await chooseRole(ui, "Teacher");
    await ui.click(screen.getByRole("combobox", { name: "School" }));
    await ui.click(await screen.findByRole("option", { name: /សាលា ក/ }));
    await ui.click(screen.getByRole("button", { name: "Create" }));
    expect(await screen.findByText("This username is taken.")).toBeInTheDocument();
    expect(screen.getByLabelText("Username")).toHaveAttribute("aria-invalid", "true");
    expect(screen.queryByTestId("temp-password")).not.toBeInTheDocument();
  });

  it("goes back on cancel", async () => {
    routes();
    renderWithProviders(<NewUserPage />);
    await userEvent.setup().click(screen.getByRole("button", { name: "Cancel" }));
    expect(back).toHaveBeenCalled();
  });
});
