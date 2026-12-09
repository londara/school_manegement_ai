// req: S5-T09, FR-RES-005, API-RES-06/09, NFR-USE-05 — report book on screen: marks / absent / not entered, totals,
// rank, mention, absences, comment, publication; PDF only once published: at once when stored, else after the job.
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { ReportBook } from "@/lib/types";
import { ReportBookView } from "./report-book";

vi.mock("next/navigation", () => ({ useSearchParams: () => new URLSearchParams("school=9") }));

const BOOK: ReportBook = {
  resultId: "r1", resultType: "PERIOD", periodId: "7", semesterId: null, academicYearId: "3",
  academicYear: "2026-2027", schoolId: "9", schoolNameKh: "សាលា ក", schoolNameEn: "School A", classId: "50",
  className: "7A", gradeId: 7, homeroomTeacher: "គ្រូ សុខា", studentId: "s1", studentCode: "C1", nameKh: "សុខ",
  nameLatin: "Sok", gender: "F", dateOfBirth: "2014-03-02",
  columns: [{ periodId: "7", type: "MONTHLY_TEST", nameKh: "ខែធ្នូ", nameEn: "December test" }],
  subjects: [
    { subjectId: "1", nameKh: "គណិត", nameEn: "Maths", maxScore: 50, coefficient: 2, counted: true,
      marks: [{ score: 45.5, absent: false }] },
    { subjectId: "2", nameKh: "ខ្មែរ", nameEn: "Khmer", maxScore: 50, coefficient: 1, counted: true,
      marks: [{ score: null, absent: true }] },
    { subjectId: "3", nameKh: "កីឡា", nameEn: "Sport", maxScore: 20, coefficient: 1, counted: false,
      marks: [{ score: null, absent: false }] },
  ],
  total: 91, average: 30.33, percent: 60.67, rank: 2, classSize: 40, mentionKh: "ល្អបង្គួរ", mentionEn: "Fair",
  letterGrade: "C", passing: true, absences: { from: "2026-12-01", to: "2026-12-31", permission: 1, noPermission: 2, late: 3 },
  teacherComment: "ខិតខំ", calculatedAt: "2026-12-08T03:00:00Z", publishedAt: "2026-12-09T03:00:00Z",
};

type Extra = Parameters<typeof routeFetch>[0];
const stub = (book: ReportBook, extra: Extra = []) => routeFetch([
  ["GET", "/api/v1/students/s1/report-book", () => json(200, book)],
  ...extra,
]);
const view = (locale: "en" | "km" = "en") => renderWithProviders(
  <ReportBookView studentId="s1" yearId="3" classId="50" target={{ type: "PERIOD", periodId: "7" }} />, locale);

describe("ReportBookView", () => {
  const assign = vi.fn();
  beforeEach(() => {
    assign.mockReset();
    vi.stubGlobal("location", { ...window.location, assign });
  });
  afterEach(() => vi.unstubAllGlobals());

  it("shows the student's marks, figures, absences and comment", async () => {
    const fetch = stub(BOOK);
    view();
    expect(await screen.findByRole("heading", { name: "Report book · សុខ" })).toBeInTheDocument();
    expect(screen.getByText("School A")).toBeInTheDocument();
    expect(screen.getByText("សុខ (Sok)")).toBeInTheDocument();
    expect(screen.getByText("គ្រូ សុខា")).toBeInTheDocument();
    expect(screen.getByRole("columnheader", { name: "December test" })).toBeInTheDocument();
    expect(screen.getByRole("row", { name: /Maths 45.5 50 2/ })).toBeInTheDocument();
    expect(screen.getByRole("row", { name: /Khmer Absent/ })).toBeInTheDocument();
    expect(screen.getByRole("row", { name: /Sport — 20 1/ })).toHaveClass("text-muted-foreground");
    expect(screen.getByTestId("book-total")).toHaveTextContent("91.00");
    const figures = screen.getByTestId("book-figures");
    expect(figures).toHaveTextContent("30.33");
    expect(figures).toHaveTextContent("2 / 40");
    expect(figures).toHaveTextContent("Fair (C)");
    expect(figures).toHaveTextContent("1 with permission, 2 without, 3 late");
    expect(screen.getByTestId("book-comment")).toHaveTextContent("ខិតខំ");
    expect(screen.getByTestId("book-publication")).toHaveTextContent("Published 09/12/2026");
    expect(screen.getByRole("link", { name: "Ranking" })).toHaveAttribute("href",
      "/scores/classes/50/ranking?type=PERIOD&period=7&school=9");
    expect(String(fetch.mock.calls[0][0]))
      .toBe("/api/v1/students/s1/report-book?academicYearId=3&resultType=PERIOD&assessmentPeriodId=7");
  });

  it("uses Khmer digits on Khmer screens", async () => {
    stub(BOOK);
    view("km");
    expect(await screen.findByText("៤៥.៥")).toBeInTheDocument();
    expect(screen.getByTestId("book-figures")).toHaveTextContent("២ / ៤០");
    expect(screen.getByRole("row", { name: /ខ្មែរ អវត្តមាន/ })).toBeInTheDocument();
  });

  it("offers the PDF only after publishing", async () => {
    stub({ ...BOOK, publishedAt: null, teacherComment: null });
    view();
    expect(await screen.findByText("The PDF can be made after publishing.")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "PDF" })).not.toBeInTheDocument();
    expect(screen.getByTestId("book-publication")).toHaveTextContent("Not published");
    expect(screen.getByTestId("book-comment")).toHaveTextContent("No comment.");
  });

  it("downloads a stored PDF at once", async () => {
    stub(BOOK, [["GET", "/api/v1/students/s1/report-book/pdf", () => json(200, {
      status: "READY", link: { downloadUrl: "/files/x?sig=1", expiresAt: "2026-12-09T03:15:00Z" }, jobId: null,
    })]]);
    view();
    await userEvent.click(await screen.findByRole("button", { name: "PDF" }));
    await waitFor(() => expect(assign).toHaveBeenCalledWith("/files/x?sig=1"));
  });

  it("waits for the job that makes the PDF, then downloads it", async () => {
    let ready = false;
    stub(BOOK, [
      ["GET", "/api/v1/students/s1/report-book/pdf", () => json(ready ? 200 : 202, ready
        ? { status: "READY", link: { downloadUrl: "/files/y", expiresAt: "2026-12-09T03:15:00Z" }, jobId: null }
        : { status: "PENDING", link: null, jobId: "88" })],
      ["GET", "/api/v1/jobs/88", () => {
        ready = true;
        return json(200, { id: "88", type: "REPORT_BOOK_PDF", status: "SUCCEEDED", progress: 100, progressMessage: null,
          result: null, resultFileId: null, error: null, createdAt: "2026-12-09T03:00:00Z", finishedAt: null });
      }],
    ]);
    view();
    await userEvent.click(await screen.findByRole("button", { name: "PDF" }));
    await waitFor(() => expect(assign).toHaveBeenCalledWith("/files/y"));
  });

  // S5-T10: parents and students read through their own endpoint (published only; the time is not shown)
  it("reads the family's book through the family endpoint and offers the PDF", async () => {
    const fetch = routeFetch([
      ["GET", "/api/v1/me/children/s1/report-book", () => json(200, { ...BOOK, publishedAt: null })],
      ["GET", "/api/v1/students/s1/report-book/pdf", () => json(200, {
        status: "READY", link: { downloadUrl: "/files/z", expiresAt: "2026-12-09T03:15:00Z" }, jobId: null,
      })],
    ]);
    renderWithProviders(<ReportBookView family studentId="s1" yearId="3" backHref="/my-children?child=s1"
      target={{ type: "PERIOD", periodId: "7" }} />);
    expect(await screen.findByRole("heading", { name: "Report book · សុខ" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back" })).toHaveAttribute("href", "/my-children?child=s1");
    expect(screen.queryByTestId("book-publication")).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "PDF" }));
    await waitFor(() => expect(assign).toHaveBeenCalledWith("/files/z"));
    expect(String(fetch.mock.calls[0][0])).toMatch(/^\/api\/v1\/me\/children\/s1\/report-book\?academicYearId=3/);
  });

  it("shows the server's message when the book cannot be read", async () => {
    routeFetch([["GET", "/api/v1/students/s1/report-book",
      () => json(404, { code: "RESULT_NOT_PUBLISHED", detail: "Not published yet." })]]);
    view();
    expect(await screen.findByText("Not published yet.")).toBeInTheDocument();
  });
});
