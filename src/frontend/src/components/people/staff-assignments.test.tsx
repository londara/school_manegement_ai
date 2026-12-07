// req: FR-ADM-004, API-STF-02 (assignment history), API-STF-06 (end assignment, INVALID_DATE_RANGE)
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Staff } from "@/lib/types";
import { StaffAssignments } from "./staff-assignments";

const STAFF: Staff = {
  id: "21", staffCode: "T-001", nameKh: "កែវ សុធា", nameLatin: null, gender: "F", dateOfBirth: null, phone: null,
  qualification: null, registeredSchoolId: "2", userId: null, version: 2,
  assignments: [
    { id: "6", schoolId: "1", schoolName: "School A", position: "TEACHER", startDate: "2025-11-01", endDate: null },
    { id: "5", schoolId: "2", schoolName: "School B", position: "LIBRARIAN", startDate: "2020-10-01", endDate: "2025-10-31" },
  ],
};

describe("StaffAssignments", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("lists current and ended assignments; only the current one can be ended", () => {
    renderWithProviders(<StaffAssignments staff={STAFF} canManage />);
    expect(screen.getByText("School A")).toBeInTheDocument();
    expect(screen.getByText("Librarian")).toBeInTheDocument();
    expect(screen.getByText("Current", { selector: "[data-slot=badge]" })).toBeInTheDocument();
    expect(screen.getByText("31/10/2025")).toBeInTheDocument();
    expect(screen.getAllByRole("button", { name: "End assignment" })).toHaveLength(1);
  });

  it("shows Khmer digits on Khmer screens", () => {
    renderWithProviders(<StaffAssignments staff={STAFF} canManage={false} />, "km");
    expect(screen.getByText("៣១/១០/២០២៥")).toBeInTheDocument();
  });

  it("is read-only without STAFF_MANAGE", () => {
    renderWithProviders(<StaffAssignments staff={STAFF} canManage={false} />);
    expect(screen.queryByRole("button", { name: "End assignment" })).not.toBeInTheDocument();
  });

  it("shows an empty history", () => {
    renderWithProviders(<StaffAssignments staff={{ ...STAFF, assignments: [] }} canManage />);
    expect(screen.getByText("Nothing found.")).toBeInTheDocument();
  });

  it("ends the current assignment with the chosen date", async () => {
    const ended = { ...STAFF, assignments: STAFF.assignments.map((a) => ({ ...a, endDate: a.endDate ?? "2026-12-03" })) };
    const fetch = routeFetch([["POST", "/api/v1/staff-assignments/6/end", () => json(200, ended)]]);
    renderWithProviders(<StaffAssignments staff={STAFF} canManage />);
    const ui = userEvent.setup();
    await ui.click(screen.getByRole("button", { name: "End assignment" }));
    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText("End the work of កែវ សុធា at School A?")).toBeInTheDocument();
    const date = within(dialog).getByLabelText("End date");
    expect(date).toHaveAttribute("min", "2025-11-01");
    fireEvent.change(date, { target: { value: "2026-12-03" } });
    await ui.click(within(dialog).getByRole("button", { name: "End assignment" }));

    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(JSON.parse(String(fetch.mock.calls[0][1]!.body))).toEqual({ endDate: "2026-12-03" });
    expect(await screen.findByText("Assignment ended.")).toBeInTheDocument();
  });

  it("shows INVALID_DATE_RANGE inside the dialog and keeps it open", async () => {
    routeFetch([["POST", "/api/v1/staff-assignments/6/end", () =>
      json(400, { code: "INVALID_DATE_RANGE", detail: "The end date is before the start date." })]]);
    renderWithProviders(<StaffAssignments staff={STAFF} canManage />);
    const ui = userEvent.setup();
    await ui.click(screen.getByRole("button", { name: "End assignment" }));
    const dialog = await screen.findByRole("dialog");
    fireEvent.change(within(dialog).getByLabelText("End date"), { target: { value: "2025-01-01" } });
    await ui.click(within(dialog).getByRole("button", { name: "End assignment" }));
    expect(await within(dialog).findByText("The end date is before the start date.")).toBeInTheDocument();

    fireEvent.change(within(dialog).getByLabelText("End date"), { target: { value: "" } });
    expect(within(dialog).getByRole("button", { name: "End assignment" })).toBeDisabled();
  });
});
