// req: FR-ADM-004, BR-053 (staff code unique: DUPLICATE_CODE), API-STF-03/04 (validation, conflicts, read-only)
import { fireEvent, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Staff } from "@/lib/types";
import { StaffForm } from "./staff-form";

const replace = vi.fn();
vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace, push: vi.fn(), back: vi.fn() }),
  useSearchParams: () => new URLSearchParams("school=1"),
  usePathname: () => "/staff/new",
}));

const STAFF: Staff = {
  id: "21", staffCode: "T-001", nameKh: "កែវ សុធា", nameLatin: null, gender: null, dateOfBirth: null,
  phone: "012 345 678", qualification: null, registeredSchoolId: "1", userId: null, version: 2, assignments: [],
};

async function fillCreate(ui: ReturnType<typeof userEvent.setup>) {
  await ui.type(screen.getByLabelText("Name (Khmer)"), "កែវ សុធា");
  await ui.click(screen.getByRole("combobox", { name: "Position" }));
  await ui.click(await screen.findByRole("option", { name: "Teacher" }));
}

describe("StaffForm errors and options", () => {
  beforeEach(() => {
    replace.mockReset();
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("checks required fields, the username and the phone before sending", async () => {
    const fetch = routeFetch([]);
    renderWithProviders(<StaffForm schoolId="1" />);
    const ui = userEvent.setup();
    fireEvent.change(screen.getByLabelText(/Start date/), { target: { value: "" } });
    await ui.type(screen.getByLabelText(/Phone/), "abc");
    await ui.click(screen.getByRole("switch", { name: /Create a login/ }));
    await ui.type(screen.getByLabelText("Username"), "a b");
    await ui.click(screen.getByRole("button", { name: "Create" }));
    expect(await screen.findAllByText("Please fill this in.")).toHaveLength(3);
    expect(screen.getAllByText("This value is not valid.")).toHaveLength(2);
    expect(fetch).not.toHaveBeenCalled();
  });

  it("puts DUPLICATE_CODE on the staff code field", async () => {
    routeFetch([["POST", "/api/v1/staff", () => json(409, { code: "DUPLICATE_CODE", detail: "This staff code is already used." })]]);
    renderWithProviders(<StaffForm schoolId="1" />);
    const ui = userEvent.setup();
    await fillCreate(ui);
    await ui.type(screen.getByLabelText(/Staff code/), "T-001");
    await ui.click(screen.getByRole("button", { name: "Create" }));
    expect(await screen.findByText("This staff code is already used.")).toBeInTheDocument();
    expect(screen.getByLabelText(/Staff code/)).toHaveAttribute("aria-invalid", "true");
  });

  it("creates without a login and opens the new record", async () => {
    const fetch = routeFetch([["POST", "/api/v1/staff", () => json(201, { staff: STAFF, temporaryPassword: null })]]);
    renderWithProviders(<StaffForm schoolId="1" />);
    const ui = userEvent.setup();
    await fillCreate(ui);
    await ui.click(screen.getByRole("combobox", { name: /Gender/ }));
    await ui.click(await screen.findByRole("option", { name: "Female" }));
    fireEvent.change(screen.getByLabelText(/Date of birth/), { target: { value: "1990-05-06" } });
    await ui.click(screen.getByRole("button", { name: "Create" }));
    await waitFor(() => expect(replace).toHaveBeenCalledWith("/staff/21?school=1"));
    expect(await screen.findByText("Staff member added.")).toBeInTheDocument();
    const body = JSON.parse(String(fetch.mock.calls[0][1]!.body));
    expect(body).toMatchObject({ gender: "F", dateOfBirth: "1990-05-06" });
    expect(body.login).toBeUndefined();
    expect(screen.queryByTestId("temp-password")).not.toBeInTheDocument();
  });

  it("shows VERSION_CONFLICT on edit", async () => {
    routeFetch([["PATCH", "/api/v1/staff/21", () =>
      json(409, { code: "VERSION_CONFLICT", detail: "Someone else changed this staff member." })]]);
    renderWithProviders(<StaffForm staff={STAFF} />);
    const ui = userEvent.setup();
    await ui.type(screen.getByLabelText(/Qualification/), "Master");
    await ui.click(screen.getByRole("button", { name: "Save" }));
    expect(await screen.findByText("Someone else changed this staff member.")).toBeInTheDocument();
  });

  it("clears the phone and sends gender, birth date and name changes", async () => {
    const fetch = routeFetch([["PATCH", "/api/v1/staff/21", () => json(200, { ...STAFF, version: 3 })]]);
    renderWithProviders(<StaffForm staff={STAFF} />);
    const ui = userEvent.setup();
    await ui.clear(screen.getByLabelText(/Phone/));
    const name = screen.getByLabelText("Name (Khmer)");
    await ui.clear(name);
    await ui.type(name, "កែវ សុធាវី");
    await ui.click(screen.getByRole("combobox", { name: /Gender/ }));
    await ui.click(await screen.findByRole("option", { name: "Male" }));
    fireEvent.change(screen.getByLabelText(/Date of birth/), { target: { value: "1988-01-02" } });
    await ui.click(screen.getByRole("button", { name: "Save" }));
    expect(await screen.findByText("Saved.")).toBeInTheDocument();
    expect(JSON.parse(String(fetch.mock.calls[0][1]!.body))).toEqual({
      version: 2, nameKh: "កែវ សុធាវី", gender: "M", dateOfBirth: "1988-01-02", phone: "",
    });
  });

  it("is read-only without STAFF_MANAGE and has no login section on edit", () => {
    routeFetch([]);
    renderWithProviders(<StaffForm staff={STAFF} readOnly />);
    expect(screen.getByLabelText("Name (Khmer)")).toBeDisabled();
    expect(screen.queryByRole("button", { name: "Save" })).not.toBeInTheDocument();
    expect(screen.queryByRole("switch", { name: /Create a login/ })).not.toBeInTheDocument();
  });
});
