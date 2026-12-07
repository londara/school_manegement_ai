// req: FR-ADM-004, API-STF-05 (add a staff member who moved from another school, by staff code)
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Staff } from "@/lib/types";
import { AddStaffDialog } from "./add-staff-dialog";

const push = vi.fn();
vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace: vi.fn(), push, back: vi.fn() }),
  useSearchParams: () => new URLSearchParams("school=1"),
  usePathname: () => "/staff",
}));

const STAFF: Staff = {
  id: "21", staffCode: "T-001", nameKh: "កែវ សុធា", nameLatin: null, gender: "F", dateOfBirth: null, phone: null,
  qualification: null, registeredSchoolId: "2", userId: null, version: 2,
  assignments: [{ id: "6", schoolId: "1", schoolName: "School A", position: "LIBRARIAN", startDate: "2026-12-01", endDate: null }],
};

async function open() {
  const ui = userEvent.setup();
  await ui.click(screen.getByRole("button", { name: "Add from another school" }));
  return { ui, dialog: await screen.findByRole("dialog") };
}

describe("AddStaffDialog", () => {
  beforeEach(() => {
    push.mockReset();
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("assigns the staff member by code and opens their page (keeping ?school=)", async () => {
    const fetch = routeFetch([["POST", "/api/v1/schools/1/staff-assignments", () => json(201, STAFF)]]);
    renderWithProviders(<AddStaffDialog schoolId="1" />);
    const { ui, dialog } = await open();
    const save = within(dialog).getByRole("button", { name: "Save" });
    expect(save).toBeDisabled();

    await ui.type(within(dialog).getByLabelText("Staff code"), " T-001 ");
    await ui.click(within(dialog).getByRole("combobox", { name: "Position" }));
    await ui.click(await screen.findByRole("option", { name: "Librarian" }));
    fireEvent.change(within(dialog).getByLabelText("Start date"), { target: { value: "2026-12-01" } });
    await ui.click(save);

    await waitFor(() => expect(push).toHaveBeenCalledWith("/staff/21?school=1"));
    expect(JSON.parse(String(fetch.mock.calls[0][1]!.body)))
      .toEqual({ staffCode: "T-001", position: "LIBRARIAN", startDate: "2026-12-01" });
    expect(await screen.findByText("Staff member added to this school.")).toBeInTheDocument();
  });

  it("shows STAFF_ALREADY_ASSIGNED inside the dialog", async () => {
    routeFetch([["POST", "/api/v1/schools/1/staff-assignments", () =>
      json(409, { code: "STAFF_ALREADY_ASSIGNED", detail: "This person already works at this school." })]]);
    renderWithProviders(<AddStaffDialog schoolId="1" />);
    const { ui, dialog } = await open();
    await ui.type(within(dialog).getByLabelText("Staff code"), "T-001");
    await ui.click(within(dialog).getByRole("button", { name: "Save" }));
    expect(await within(dialog).findByText("This person already works at this school.")).toBeInTheDocument();
    expect(push).not.toHaveBeenCalled();
  });

  it("shows the not-found message for an unknown code, and clears it when reopened", async () => {
    routeFetch([["POST", "/api/v1/schools/1/staff-assignments", () =>
      json(404, { code: "NOT_FOUND", detail: "No staff member has this code." })]]);
    renderWithProviders(<AddStaffDialog schoolId="1" />);
    const { ui, dialog } = await open();
    await ui.type(within(dialog).getByLabelText("Staff code"), "X-404");
    await ui.click(within(dialog).getByRole("button", { name: "Save" }));
    expect(await within(dialog).findByText("No staff member has this code.")).toBeInTheDocument();

    await ui.click(within(dialog).getByText("Cancel", { selector: "button" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    const again = await open();
    expect(within(again.dialog).queryByText("No staff member has this code.")).not.toBeInTheDocument();
  });
});
