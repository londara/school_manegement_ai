// req: FR-ADM-004, API-STF-02 (details + assignment history), API-STF-04 (edit with version), API-STF-06 (end)
import { screen } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Staff } from "@/lib/types";
import { meWith } from "../../fixtures";
import StaffMemberPage from "./page";

let search = "";
vi.mock("next/navigation", () => ({
  useParams: () => ({ id: "21" }),
  useSearchParams: () => new URLSearchParams(search),
}));
// The form and the history have their own tests; here only what the page passes to them matters.
vi.mock("@/components/people/staff-form", () => ({
  staffKey: (id: string) => ["staff-detail", id],
  StaffForm: ({ staff, readOnly }: { staff: Staff; readOnly: boolean }) =>
    <p>form v{staff.version} {readOnly ? "read-only" : "editable"}</p>,
}));
vi.mock("@/components/people/staff-assignments", () => ({
  StaffAssignments: ({ canManage }: { canManage: boolean }) => <p>history {canManage ? "manage" : "view"}</p>,
}));

const STAFF: Staff = {
  id: "21", staffCode: "T-001", nameKh: "កែវ សុធា", nameLatin: "Keo Sothea", gender: "F", dateOfBirth: null,
  phone: null, qualification: null, registeredSchoolId: "1", userId: "90", version: 2,
  assignments: [
    { id: "4", schoolId: "2", schoolName: "School B", position: "LIBRARIAN", startDate: "2020-01-01", endDate: "2026-10-31" },
    { id: "5", schoolId: "1", schoolName: "School A", position: "TEACHER", startDate: "2026-11-01", endDate: null },
  ],
};

describe("Staff member page", () => {
  beforeEach(() => {
    search = "";
  });

  it("shows name, code, current position and login, with an editable form for STAFF_MANAGE", async () => {
    routeFetch([
      ["GET", "/api/v1/me", () => json(200, meWith(["STAFF_MANAGE"]))],
      ["GET", "/api/v1/staff/21", () => json(200, STAFF)],
    ]);
    renderWithProviders(<StaffMemberPage />);
    expect(await screen.findByRole("heading", { level: 1, name: "កែវ សុធា" })).toBeInTheDocument();
    expect(screen.getByText("Keo Sothea")).toBeInTheDocument();
    expect(screen.getByText("T-001")).toBeInTheDocument();
    expect(screen.getByText("Teacher")).toBeInTheDocument(); // the open assignment, not the ended one
    expect(screen.queryByText("Librarian")).not.toBeInTheDocument();
    expect(screen.getByText("Has login")).toBeInTheDocument();
    expect(await screen.findByText("form v2 editable")).toBeInTheDocument();
    expect(screen.getByText("history manage")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back" })).toHaveAttribute("href", "/staff");
  });

  it("is read-only without STAFF_MANAGE and keeps ?school= on the back link", async () => {
    search = "school=9";
    routeFetch([
      ["GET", "/api/v1/me", () => json(200, meWith(["STAFF_VIEW"]))],
      ["GET", "/api/v1/staff/21", () => json(200, { ...STAFF, userId: null, staffCode: null, assignments: [] })],
    ]);
    renderWithProviders(<StaffMemberPage />);
    expect(await screen.findByText("form v2 read-only")).toBeInTheDocument();
    expect(screen.getByText("history view")).toBeInTheDocument();
    expect(screen.queryByText("Has login")).not.toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back" })).toHaveAttribute("href", "/staff?school=9");
  });

  it("shows the server message when the staff member cannot be loaded", async () => {
    routeFetch([
      ["GET", "/api/v1/me", () => json(200, meWith(["STAFF_MANAGE"]))],
      ["GET", "/api/v1/staff/21", () => json(404, { code: "NOT_FOUND", detail: "This staff member does not exist." })],
    ]);
    renderWithProviders(<StaffMemberPage />);
    expect(await screen.findByText("This staff member does not exist.")).toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 1, name: "Staff" })).toBeInTheDocument();
  });

  it("shows the staff code with Khmer digits in Khmer", async () => {
    routeFetch([
      ["GET", "/api/v1/me", () => json(200, meWith(["STAFF_MANAGE"]))],
      ["GET", "/api/v1/staff/21", () => json(200, STAFF)],
    ]);
    renderWithProviders(<StaffMemberPage />, "km");
    expect(await screen.findByText("T-០០១")).toBeInTheDocument();
  });
});
