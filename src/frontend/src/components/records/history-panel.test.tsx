// req: S7-T10 — FR-STU-006/007 (history with sources, prior years), FR-RES-006 (exams), API-TRF-05 (certificates)
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import { STUDENT } from "@/components/people/test-fixtures";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { ExamResult, PriorYear, Timeline } from "@/lib/types";
import { HistoryPanel } from "./history-panel";

const PRIOR: PriorYear = {
  priorEducationId: "4", academicYear: "2019-2020", gradeId: 1, schoolId: null, schoolName: "Wat Phnom Primary",
  result: "PROMOTED", average: "81.50", note: null, version: 0,
};
const EXAM: ExamResult = {
  examResultId: "9", studentId: "55", studentCode: "S-1", nameKh: "សុខ ដារា", nameLatin: null, gender: "F",
  academicYearId: "3", academicYear: "2025-2026", schoolId: "1", schoolName: "School A", examType: "GRADE_9",
  candidateNumber: "A12", trackId: null, totalScore: "250", overallGrade: "B", passed: true, subjectGrades: {}, version: 2,
};
const TIMELINE: Timeline = {
  studentId: "55",
  years: [
    { source: "PRIOR", sourceId: "4", academicYear: "2019-2020", gradeId: 1, schoolId: null, schoolName: "Wat Phnom Primary",
      className: null, status: null, result: "PROMOTED", repeater: false, average: "81.50" },
    { source: "ENROLLMENT", sourceId: "77", academicYear: "2025-2026", gradeId: 7, schoolId: "1", schoolName: "School A",
      className: "7A", status: "ACTIVE", result: null, repeater: true, average: null },
  ],
  transfers: [{ transferId: "5", transferType: "MID_YEAR", status: "ACCEPTED", fromSchoolName: "School B",
    toSchoolName: "School A", requestedOn: "2025-11-03", decidedOn: "2025-11-05", transferLetterNo: "12/25" }],
  nationalExams: [{ examResultId: "9", examType: "GRADE_9", academicYear: "2025-2026", schoolName: "School A",
    passed: true, overallGrade: "B", totalScore: "250", candidateNumber: "A12" }],
  certificates: [{ certificateId: "6", certificateType: "PRIMARY_COMPLETION", academicYear: "2024-2025", schoolId: null,
    schoolName: null, certificateNumber: "PC-1", issuedOn: "2025-07-01", note: null, version: 1 }],
};
const YEARS = [{ id: "3", name: "2025-2026", startDate: "2025-11-01", endDate: "2026-08-31", current: true }];

const routes = (extra: Parameters<typeof routeFetch>[0] = []) => routeFetch([
  ["GET", "/api/v1/students/55/history", () => json(200, TIMELINE)],
  ["GET", "/api/v1/students/55/prior-education", () => json(200, [PRIOR])],
  ["GET", "/api/v1/students/55/national-exams", () => json(200, [EXAM])],
  ["GET", "/api/v1/academic-years", () => json(200, { items: YEARS })],
  ...extra,
]);
const body = (fetch: ReturnType<typeof routeFetch>, method: string, url: string) =>
  JSON.parse(String(fetch.mock.calls.find(([u, i]) => u === url && i?.method === method)![1]!.body));

describe("HistoryPanel", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("shows every year with its source, transfers, exams and certificates", async () => {
    routes();
    renderWithProviders(<HistoryPanel student={STUDENT} canEdit={false} />);
    expect(await screen.findByText("2019-2020")).toBeInTheDocument();
    expect(screen.getByText("Entered by hand")).toBeInTheDocument();
    expect(screen.getByText("In the system")).toBeInTheDocument();
    expect(screen.getByText("Promoted")).toBeInTheDocument();
    expect(screen.getByText("Average 81.50")).toBeInTheDocument();
    expect(screen.getByText("Studying")).toBeInTheDocument();
    expect(screen.getByText("Repeater")).toBeInTheDocument();
    expect(screen.getByText("School B → School A")).toBeInTheDocument();
    expect(screen.getByText("Grade 9 national exam")).toBeInTheDocument();
    expect(screen.getByText("Passed")).toBeInTheDocument();
    expect(screen.getByText("Primary school completion")).toBeInTheDocument();
    // read-only: no add or edit buttons
    expect(screen.queryByRole("button", { name: /Add/ })).not.toBeInTheDocument();
  });

  it("shows years and numbers with Khmer digits in Khmer", async () => {
    routes();
    renderWithProviders(<HistoryPanel student={STUDENT} canEdit={false} />, "km");
    expect(await screen.findByText("២០១៩-២០២០")).toBeInTheDocument();
    expect(screen.getByText("ថ្នាក់ទី៧")).toBeInTheDocument();
    expect(screen.getByText("បញ្ចូលដោយដៃ")).toBeInTheDocument();
  });

  it("adds a prior year typed with Khmer digits and edits one with its version", async () => {
    const fetch = routes([
      ["POST", "/api/v1/students/55/prior-education", () => json(201, PRIOR)],
      ["PUT", "/api/v1/students/55/prior-education/4", () => json(200, PRIOR)],
    ]);
    renderWithProviders(<HistoryPanel student={STUDENT} canEdit />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Add a prior year" }));
    let dialog = await screen.findByRole("dialog");
    await ui.click(within(dialog).getByRole("button", { name: "Save" }));
    expect(await within(dialog).findAllByText("Please fill this in.")).toHaveLength(2);
    await ui.type(within(dialog).getByLabelText("School year"), "២០១៨-២០១៩");
    await ui.click(within(dialog).getByRole("combobox", { name: "Grade" }));
    await ui.click(await screen.findByRole("option", { name: "Grade 2" }));
    await ui.type(within(dialog).getByLabelText(/Average/), "៧៥.៥");
    await ui.click(within(dialog).getByRole("button", { name: "Save" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(body(fetch, "POST", "/api/v1/students/55/prior-education")).toEqual({ academicYear: "2018-2019", gradeId: 2, average: "75.5" });

    await ui.click(screen.getByRole("button", { name: "Edit 2019-2020" }));
    dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByDisplayValue("Wat Phnom Primary")).toHaveAttribute("id", "py-school");
    await ui.click(within(dialog).getByRole("button", { name: "Save" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(body(fetch, "PUT", "/api/v1/students/55/prior-education/4")).toMatchObject({
      academicYear: "2019-2020", gradeId: 1, schoolName: "Wat Phnom Primary", result: "PROMOTED", version: 0,
    });
  });

  it("puts a server field problem on the field", async () => {
    routes([["POST", "/api/v1/students/55/prior-education", () => json(422, {
      code: "VALIDATION_FAILED", detail: "Check the fields.",
      errors: [{ field: "academicYear", code: "INVALID_FORMAT", message: "The year cannot be in the future." }],
    })]]);
    renderWithProviders(<HistoryPanel student={STUDENT} canEdit />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Add a prior year" }));
    const dialog = await screen.findByRole("dialog");
    await ui.type(within(dialog).getByLabelText("School year"), "2040-2041");
    await ui.click(within(dialog).getByRole("combobox", { name: "Grade" }));
    await ui.click(await screen.findByRole("option", { name: "Grade 3" }));
    await ui.click(within(dialog).getByRole("button", { name: "Save" }));
    expect(await within(dialog).findByText("The year cannot be in the future.")).toBeInTheDocument();
  });

  it("adds a national exam result for this school; F means not passed", async () => {
    const fetch = routes([["POST", "/api/v1/schools/1/national-exams", () => json(201, EXAM)]]);
    renderWithProviders(<HistoryPanel student={{ ...STUDENT, studentCode: "S-1" }} canEdit />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Add a result" }));
    const dialog = await screen.findByRole("dialog");
    await ui.click(within(dialog).getByRole("combobox", { name: "Exam" }));
    await ui.click(await screen.findByRole("option", { name: "Grade 12 national exam" }));
    await ui.click(within(dialog).getByRole("combobox", { name: "Grade" }));
    await ui.click(await screen.findByRole("option", { name: "F" }));
    expect(within(dialog).getByRole("checkbox", { name: "Passed" })).not.toBeChecked();
    await ui.click(within(dialog).getByRole("button", { name: "Save" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(body(fetch, "POST", "/api/v1/schools/1/national-exams")).toEqual({
      studentCode: "S-1", academicYearId: 3, examType: "GRADE_12", overallGrade: "F", passed: false,
    });
  });

  it("edits a certificate with its version", async () => {
    const fetch = routes([["PUT", "/api/v1/students/55/certificates/6", () => json(200, {})]]);
    renderWithProviders(<HistoryPanel student={STUDENT} canEdit />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Edit certificate" }));
    const dialog = await screen.findByRole("dialog");
    await ui.clear(within(dialog).getByLabelText(/Certificate number/));
    await ui.type(within(dialog).getByLabelText(/Certificate number/), "PC-2");
    await ui.click(within(dialog).getByRole("button", { name: "Save" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(body(fetch, "PUT", "/api/v1/students/55/certificates/6")).toEqual({
      certificateType: "PRIMARY_COMPLETION", academicYear: "2024-2025", certificateNumber: "PC-2",
      issuedOn: "2025-07-01", version: 1,
    });
  });
});
