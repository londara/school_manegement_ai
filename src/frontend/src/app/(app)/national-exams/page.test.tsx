// req: S7-T10 — FR-RES-006, API-NEX-03 (pass list with sat / passed / female), API-NEX-01 (import)
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { currentQuery, meWith } from "../fixtures";
import NationalExamsPage from "./page";

vi.mock("next/navigation", () => ({
  useSearchParams: () => new URLSearchParams(""),
  usePathname: () => "/national-exams",
  useRouter: () => ({ replace: vi.fn(), push: vi.fn() }),
}));

const YEARS = [
  { id: "3", name: "2025-2026", startDate: "2025-11-01", endDate: "2026-08-31", current: true },
  { id: "2", name: "2024-2025", startDate: "2024-11-01", endDate: "2025-08-31", current: false },
];
const RESULT = {
  examResultId: "9", studentId: "55", studentCode: "2026-0001", nameKh: "សុខ ដារា", nameLatin: null, gender: "F",
  academicYearId: "3", academicYear: "2025-2026", schoolId: "1", schoolName: "School A", examType: "GRADE_9",
  candidateNumber: "A12", trackId: null, totalScore: "250", overallGrade: "B", passed: true, subjectGrades: {}, version: 0,
};

describe("National exams page", () => {
  it("shows the current year's pass list with counts, and switches exam", async () => {
    const queries: URLSearchParams[] = [];
    routeFetch([
      ["GET", "/api/v1/me", () => json(200, meWith(["STUDENT_EDIT", "RESULT_VIEW"]))],
      ["GET", "/api/v1/academic-years", () => json(200, { items: YEARS })],
      ["GET", "/api/v1/schools/1/national-exams", () => {
        queries.push(currentQuery());
        return json(200, { sat: 40, passed: 31, female: 22, results: [RESULT] });
      }],
    ]);
    renderWithProviders(<NationalExamsPage />);
    expect(await screen.findByText("សុខ ដារា")).toBeInTheDocument();
    expect(screen.getByText("40")).toBeInTheDocument();
    expect(screen.getByText("31")).toBeInTheDocument();
    expect(queries[0].get("academicYearId")).toBe("3");
    expect(queries[0].get("examType")).toBe("GRADE_9");
    // the school imports the published list
    expect(screen.getByText(/The published list for one year and exam/)).toBeInTheDocument();

    const ui = userEvent.setup();
    await ui.click(screen.getByRole("combobox", { name: "Exam" }));
    await ui.click(await screen.findByRole("option", { name: "Grade 12 national exam" }));
    await waitFor(() => expect(queries.at(-1)!.get("examType")).toBe("GRADE_12"));
  });

  it("shows counts with Khmer digits and no import without STUDENT_EDIT", async () => {
    routeFetch([
      ["GET", "/api/v1/me", () => json(200, meWith(["RESULT_VIEW"]))],
      ["GET", "/api/v1/academic-years", () => json(200, { items: YEARS })],
      ["GET", "/api/v1/schools/1/national-exams", () => json(200, { sat: 40, passed: 31, female: 22, results: [] })],
    ]);
    renderWithProviders(<NationalExamsPage />, "km");
    expect(await screen.findByText("៤០")).toBeInTheDocument();
    expect(screen.queryByText(/បញ្ជីដែលបានប្រកាស/)).not.toBeInTheDocument();
  });
});
