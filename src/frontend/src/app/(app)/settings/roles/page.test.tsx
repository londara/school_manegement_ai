// req: S1-T15, FR-AUTH-007 (roles and permissions as data), API-ROLE-01..03 (SYSTEM_ADMIN)
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { toast } from "sonner";
import { beforeEach, describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { PermissionItem, RoleItem } from "@/lib/types";
import RolesPage from "./page";

const PERMISSIONS: PermissionItem[] = [
  { id: "1", code: "STUDENT_EDIT", description: "Add and change students" },
  { id: "2", code: "STAFF_MANAGE", description: "Manage staff" },
  { id: "3", code: "USER_MANAGE", description: "Manage users" },
];

const ROLES: RoleItem[] = [
  { id: "10", code: "TEACHER", nameKh: "គ្រូ", nameEn: "Teacher", scopeType: "SCHOOL", rank: 10, permissions: [] },
  { id: "1", code: "SUPER_ADMIN", nameKh: "អ្នកគ្រប់គ្រងកំពូល", nameEn: "Super admin", scopeType: "SYSTEM", rank: 100,
    permissions: ["STUDENT_EDIT", "STAFF_MANAGE", "USER_MANAGE"] },
  { id: "5", code: "SCHOOL_ADMIN", nameKh: "អ្នកគ្រប់គ្រងសាលា", nameEn: "School admin", scopeType: "SCHOOL", rank: 50,
    permissions: ["STUDENT_EDIT"] },
];

type Routes = Parameters<typeof routeFetch>[0];
const routes = (extra: Routes = []) => routeFetch([
  ["GET", "/api/v1/roles", () => json(200, ROLES)],
  ["GET", "/api/v1/permissions", () => json(200, PERMISSIONS)],
  ...extra,
]);
const puts = (fetch: ReturnType<typeof routeFetch>) => fetch.mock.calls.filter(([, i]) => i?.method === "PUT");

async function openRole(name: string) {
  const ui = userEvent.setup();
  await ui.click(await screen.findByRole("button", { name }));
  return ui;
}

describe("Roles page", () => {
  beforeEach(() => {
    toast.dismiss();
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("lists roles by rank and shows the super admin role read-only", async () => {
    routes();
    renderWithProviders(<RolesPage />);
    const nav = await screen.findByRole("navigation", { name: "Roles & permissions" });
    const names = [...nav.querySelectorAll("button")].map((b) => b.textContent);
    expect(names).toEqual(["Super admin", "School admin", "Teacher"]);
    expect(screen.getByRole("button", { name: "Super admin" })).toHaveAttribute("aria-current", "page");
    expect(screen.getByText("SUPER_ADMIN")).toBeInTheDocument();
    expect(screen.getByText("Rank: 100")).toBeInTheDocument();
    expect(screen.getByRole("checkbox", { name: "STAFF_MANAGE" })).toBeChecked();
    expect(screen.getByRole("checkbox", { name: "STAFF_MANAGE" })).toBeDisabled();
    expect(screen.queryByRole("button", { name: "Save" })).not.toBeInTheDocument();
  });

  it("saves the changed permissions of a role", async () => {
    const fetch = routes([["PUT", "/api/v1/roles/5/permissions", (b) =>
      json(200, { ...ROLES[2], permissions: (b as { permissionCodes: string[] }).permissionCodes })]]);
    renderWithProviders(<RolesPage />);
    const ui = await openRole("School admin");
    expect(screen.getByRole("checkbox", { name: "STUDENT_EDIT" })).toBeChecked();
    expect(screen.getByRole("button", { name: "Save" })).toBeDisabled();

    await ui.click(screen.getByRole("checkbox", { name: "STAFF_MANAGE" }));
    await ui.click(screen.getByRole("checkbox", { name: "STUDENT_EDIT" }));
    await ui.click(screen.getByRole("button", { name: "Save" }));

    expect(await screen.findByText("Saved.")).toBeInTheDocument();
    expect(JSON.parse(String(puts(fetch)[0][1]!.body))).toEqual({ permissionCodes: ["STAFF_MANAGE"] });
    // the saved state is the new baseline: nothing left to save
    await waitFor(() => expect(screen.getByRole("button", { name: "Save" })).toBeDisabled());
    expect(screen.getByRole("checkbox", { name: "STAFF_MANAGE" })).toBeChecked();
  });

  it("cancel puts back the saved permissions", async () => {
    routes();
    renderWithProviders(<RolesPage />);
    const ui = await openRole("Teacher");
    await ui.click(screen.getByRole("checkbox", { name: "USER_MANAGE" }));
    expect(screen.getByRole("button", { name: "Save" })).toBeEnabled();
    await ui.click(screen.getByRole("button", { name: "Cancel" }));
    expect(screen.getByRole("checkbox", { name: "USER_MANAGE" })).not.toBeChecked();
    expect(screen.getByRole("button", { name: "Save" })).toBeDisabled();
  });

  it("shows a refused save as a toast and keeps the draft", async () => {
    routes([["PUT", "/api/v1/roles/10/permissions", () =>
      json(403, { code: "FORBIDDEN", detail: "Only the super admin can change roles." })]]);
    renderWithProviders(<RolesPage />);
    const ui = await openRole("Teacher");
    await ui.click(screen.getByRole("checkbox", { name: "USER_MANAGE" }));
    await ui.click(screen.getByRole("button", { name: "Save" }));
    expect(await screen.findByText("Only the super admin can change roles.")).toBeInTheDocument();
    expect(screen.getByRole("checkbox", { name: "USER_MANAGE" })).toBeChecked();
  });

  it("shows the error when the permissions cannot be loaded", async () => {
    routeFetch([
      ["GET", "/api/v1/roles", () => json(200, ROLES)],
      ["GET", "/api/v1/permissions", () => json(403, { code: "FORBIDDEN", detail: "System admins only." })],
    ]);
    renderWithProviders(<RolesPage />);
    expect(await screen.findByText("System admins only.")).toBeInTheDocument();
    expect(screen.queryByRole("navigation")).not.toBeInTheDocument();
  });

  it("shows Khmer names and digits in Khmer", async () => {
    routes();
    renderWithProviders(<RolesPage />, "km");
    expect(await screen.findByRole("button", { name: "គ្រូ" })).toBeInTheDocument();
    expect(screen.getByText(/១០០/)).toBeInTheDocument();
  });
});
