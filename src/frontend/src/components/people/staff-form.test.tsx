// req: FR-ADM-004, API-STF-03 (create with login → one-time temporary password), API-STF-04 (PATCH with version)
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Staff } from "@/lib/types";
import { StaffForm } from "./staff-form";

const replace = vi.fn();
vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace, push: vi.fn(), back: vi.fn() }),
  useSearchParams: () => new URLSearchParams(),
  usePathname: () => "/staff/new",
}));

const STAFF: Staff = {
  id: "21", staffCode: "T-001", nameKh: "កែវ សុធា", nameLatin: "Keo Sothea", gender: "F", dateOfBirth: null,
  phone: null, qualification: null, registeredSchoolId: "1", userId: "90", version: 2,
  assignments: [{ id: "5", schoolId: "1", schoolName: "School A", position: "TEACHER", startDate: "2026-11-01", endDate: null }],
};

describe("StaffForm", () => {
  beforeEach(() => {
    replace.mockReset();
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("creates a staff member with a login and shows the temporary password once", async () => {
    const fetch = routeFetch([
      ["POST", "/api/v1/staff", () => json(201, { staff: STAFF, temporaryPassword: "Tmp-9x7Q2k" })],
    ]);
    renderWithProviders(<StaffForm schoolId="1" />);
    const ui = userEvent.setup();
    await ui.type(screen.getByLabelText("Name (Khmer)"), "កែវ សុធា");
    await ui.click(screen.getByRole("combobox", { name: "Position" }));
    await ui.click(await screen.findByRole("option", { name: "Teacher" }));
    await ui.click(screen.getByRole("switch", { name: /Create a login/ }));
    await ui.type(screen.getByLabelText("Username"), "keo.sothea");
    await ui.click(screen.getByRole("button", { name: "Create" }));

    expect(await screen.findByTestId("temp-password")).toHaveTextContent("Tmp-9x7Q2k");
    const post = fetch.mock.calls.find(([, i]) => i?.method === "POST")!;
    const body = JSON.parse(String(post[1]!.body));
    expect(body).toMatchObject({
      schoolId: 1, position: "TEACHER", nameKh: "កែវ សុធា", login: { username: "keo.sothea", roleCode: "TEACHER" },
    });
    expect(body.startDate).toMatch(/^\d{4}-\d{2}-\d{2}$/);
    expect((post[1]!.headers as Record<string, string>)["Idempotency-Key"]).toBeTruthy();

    await ui.click(screen.getByText("Close", { selector: "button" }));
    await waitFor(() => expect(replace).toHaveBeenCalledWith("/staff/21"));
  });

  it("puts USERNAME_TAKEN on the username field", async () => {
    routeFetch([["POST", "/api/v1/staff", () => json(409, { code: "USERNAME_TAKEN", detail: "This username is taken." })]]);
    renderWithProviders(<StaffForm schoolId="1" />);
    const ui = userEvent.setup();
    await ui.type(screen.getByLabelText("Name (Khmer)"), "កែវ សុធា");
    await ui.click(screen.getByRole("combobox", { name: "Position" }));
    await ui.click(await screen.findByRole("option", { name: "Teacher" }));
    await ui.click(screen.getByRole("switch", { name: /Create a login/ }));
    await ui.type(screen.getByLabelText("Username"), "taken");
    await ui.click(screen.getByRole("button", { name: "Create" }));
    expect(await screen.findByText("This username is taken.")).toBeInTheDocument();
    expect(screen.queryByTestId("temp-password")).not.toBeInTheDocument();
  });

  it("sends only changed fields with the version and clears an emptied text", async () => {
    const fetch = routeFetch([["PATCH", "/api/v1/staff/21", () => json(200, { ...STAFF, version: 3 })]]);
    renderWithProviders(<StaffForm staff={STAFF} />);
    const ui = userEvent.setup();
    await ui.clear(screen.getByLabelText(/Name \(Latin letters\)/));
    await ui.type(screen.getByLabelText(/Qualification/), "Bachelor");
    await ui.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(fetch).toHaveBeenCalled());
    expect(JSON.parse(String(fetch.mock.calls[0][1]!.body))).toEqual({ version: 2, nameLatin: "", qualification: "Bachelor" });
  });
});
