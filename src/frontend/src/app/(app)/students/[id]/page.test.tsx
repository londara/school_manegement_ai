// req: FR-STU-001/002/004/005, API-STU-04 (details), BR-009 (class S data only with permission), S7-T10 (tabs, transfer out)
import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Student } from "@/lib/types";
import { meWith } from "../../fixtures";
import StudentPage from "./page";

let search = "";
vi.mock("next/navigation", () => ({
  useParams: () => ({ id: "55" }),
  useSearchParams: () => new URLSearchParams(search),
}));
// The form and the guardians have their own tests; here only what the page passes to them matters.
vi.mock("@/components/people/student-form", () => ({
  studentKey: (id: string) => ["student", id],
  StudentForm: ({ student, readOnly }: { student: Student; readOnly: boolean }) =>
    <p>form v{student.version} {readOnly ? "read-only" : "editable"}</p>,
}));
vi.mock("@/components/people/guardians-panel", () => ({
  GuardiansPanel: ({ studentId, canEdit }: { studentId: string; canEdit: boolean }) =>
    <p>guardians of {studentId} {canEdit ? "edit" : "view"}</p>,
}));

const STUDENT: Student = {
  id: "55", studentCode: "TMP-2026-0001", temporary: true, schoolId: "1", nameKh: "សុខ ដារា", nameLatin: "Sok Dara",
  gender: "F", dateOfBirth: "2015-03-02", placeOfBirth: null, communeId: null, village: null, addressDetail: null,
  classId: null, className: null, gradeId: null, sensitiveVisible: false, sensitive: null, codeChanges: [], version: 3, hasLogin: false,
};

const routes = (permissions: string[], student: () => Response) => routeFetch([
  ["GET", "/api/v1/me", () => json(200, meWith(permissions))],
  ["GET", "/api/v1/students/55", student],
]);

describe("Student page", () => {
  beforeEach(() => {
    search = "";
  });

  it("shows the ID, the temporary badge and no class yet; editable with STUDENT_EDIT", async () => {
    routes(["STUDENT_EDIT"], () => json(200, STUDENT));
    renderWithProviders(<StudentPage />);
    expect(await screen.findByRole("heading", { level: 1, name: "សុខ ដារា" })).toBeInTheDocument();
    expect(screen.getByText("TMP-2026-0001")).toBeInTheDocument();
    expect(screen.getByText("Temporary ID")).toBeInTheDocument();
    expect(screen.getByText("Class: No class yet")).toBeInTheDocument();
    expect(await screen.findByText("form v3 editable")).toBeInTheDocument();
    expect(screen.getByText("guardians of 55 edit")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back" })).toHaveAttribute("href", "/students");
  });

  it("is read-only without STUDENT_EDIT, shows the class and keeps ?school=", async () => {
    search = "school=9";
    routes(["STUDENT_VIEW"], () => json(200, { ...STUDENT, temporary: false, studentCode: "2026-0001", className: "7A" }));
    renderWithProviders(<StudentPage />);
    expect(await screen.findByText("Class: 7A")).toBeInTheDocument();
    expect(screen.queryByText("Temporary ID")).not.toBeInTheDocument();
    expect(await screen.findByText("form v3 read-only")).toBeInTheDocument();
    expect(screen.getByText("guardians of 55 view")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back" })).toHaveAttribute("href", "/students?school=9");
  });

  it("shows the server message when the student cannot be loaded", async () => {
    routes(["STUDENT_EDIT"], () => json(403, { code: "FORBIDDEN", detail: "This student is in another school." }));
    renderWithProviders(<StudentPage />);
    expect(await screen.findByText("This student is in another school.")).toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 1, name: "Students" })).toBeInTheDocument();
  });

  it("offers transfer out with TRANSFER_MANAGE for a student in a class, and opens the History tab", async () => {
    routeFetch([
      ["GET", "/api/v1/me", () => json(200, meWith(["STUDENT_EDIT", "TRANSFER_MANAGE"]))],
      ["GET", "/api/v1/students/55", () => json(200, { ...STUDENT, classId: "70", className: "7A" })],
      ["GET", "/api/v1/students/55/history", () =>
        json(200, { studentId: "55", years: [], transfers: [], nationalExams: [], certificates: [] })],
      ["GET", "/api/v1/students/55/prior-education", () => json(200, [])],
      ["GET", "/api/v1/students/55/national-exams", () => json(200, [])],
    ]);
    renderWithProviders(<StudentPage />);
    expect(await screen.findByRole("button", { name: "Transfer out" })).toBeInTheDocument();
    expect(screen.getByText("Student login")).toBeInTheDocument();
    await userEvent.setup().click(screen.getByRole("tab", { name: "History" }));
    expect(await screen.findByText("No school years recorded yet.")).toBeInTheDocument();
  });

  it("does not offer transfer out without a class or without TRANSFER_MANAGE", async () => {
    routes(["STUDENT_EDIT"], () => json(200, { ...STUDENT, classId: "70", className: "7A" }));
    renderWithProviders(<StudentPage />);
    expect(await screen.findByText("Class: 7A")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Transfer out" })).not.toBeInTheDocument();
  });

  it("shows the student ID with Khmer digits in Khmer", async () => {
    routes(["STUDENT_EDIT"], () => json(200, STUDENT));
    renderWithProviders(<StudentPage />, "km");
    expect(await screen.findByText("TMP-២០២៦-០០០១")).toBeInTheDocument();
  });
});
