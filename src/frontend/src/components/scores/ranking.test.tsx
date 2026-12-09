// req: S4-T07, FR-RES-003, NFR-USE-05 — ranking list: rank / class size with ties, totals to 2 decimals, mention,
// not-calculated state, Khmer digits, printable.
// req: S5-T09, FR-RES-002/004/005 — publish (director), homeroom comment until published, report book links, class PDF.
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Me, RankingList, RankRow } from "@/lib/types";
import { RankingView } from "./ranking";

vi.mock("next/navigation", () => ({ useSearchParams: () => new URLSearchParams("school=9") }));

const row = (rank: number, id: string, name: string, average: number, mentionEn: string | null, passing: boolean | null): RankRow => ({
  rank, classSize: 4, enrollmentId: id, studentId: `s${id}`, studentCode: `C${id}`, nameKh: name, nameLatin: `Latin ${id}`,
  gender: "F", total: average * 6, average, percent: average * 2, mentionKh: mentionEn ? `និទ្ទេស ${id}` : null,
  mentionEn, letterGrade: mentionEn ? "B" : null, passing, resultId: `r${id}`, teacherComment: null,
});
const LIST: RankingList = {
  classId: "50", className: "7A", resultType: "PERIOD", periodId: "7", semesterId: null,
  calculatedAt: "2026-12-08T03:00:00Z", publishedAt: null,
  rows: [row(1, "1", "សុខ", 45.5, "Very good", true), row(2, "2", "ចាន់", 30, "Good", true),
    row(2, "3", "កែវ", 30, "Good", true), row(4, "4", "វណ្ណា", 12.25, "Fail", false)],
};
const me = (permissions: string[], role: string): Me => ({
  id: "7", username: "u", displayName: "U", phone: null, email: null, preferredLanguage: "en", mustChangePassword: false,
  permissions, roles: [{ code: role, nameKh: role, nameEn: role, scopeType: "SCHOOL", scopeId: "9" }],
});
const DIRECTOR = me(["SCORE_APPROVE", "RESULT_VIEW"], "SCHOOL_DIRECTOR");
const TEACHER = me(["SCORE_ENTER", "RESULT_VIEW"], "TEACHER");
const CLASS = {
  id: "50", schoolId: "9", academicYearId: "3", name: "7A", gradeId: 7, trackId: null, shift: "MORNING",
  homeroomId: null, homeroomName: null, room: null, students: 4, girls: 4, version: 0,
};

type Extra = Parameters<typeof routeFetch>[0];
const stub = (list: RankingList, who: Me = DIRECTOR, extra: Extra = []) => routeFetch([
  ["GET", "/api/v1/me", () => json(200, who)],
  ["GET", "/api/v1/auth/csrf", () => json(200, { token: "t" })],
  ["GET", "/api/v1/me/teaching", () => json(200, {
    academicYearId: "3",
    classes: [{ classId: "50", className: "7A", gradeId: 7, schoolId: "9", homeroom: true, students: 4, subjects: [] }],
  })],
  ["GET", "/api/v1/classes/50", () => json(200, CLASS)],
  ["GET", "/api/v1/classes/50/results", () => json(200, list)],
  ...extra,
]);

describe("RankingView", () => {
  it("lists rank / class size with ties, the figures and the mention", async () => {
    const fetch = stub(LIST);
    renderWithProviders(<RankingView classId="50" target={{ type: "PERIOD", periodId: "7" }} />);
    expect(await screen.findByRole("heading", { name: "Ranking · 7A" })).toBeInTheDocument();
    const rows = screen.getAllByRole("row").slice(1);
    expect(rows.map((r) => within(r).getAllByRole("cell")[0].textContent)).toEqual(["1 / 4", "2 / 4", "2 / 4", "4 / 4"]);
    expect(rows[0]).toHaveTextContent("273.00");
    expect(rows[0]).toHaveTextContent("45.50");
    expect(rows[0]).toHaveTextContent("Very good (B)");
    expect(rows[3]).toHaveTextContent("12.25");
    expect(within(rows[3]).getByText(/Fail/)).toHaveClass("text-destructive");
    expect(screen.getByText(/Calculated 08\/12\/2026/)).toBeInTheDocument();
    expect(await screen.findByRole("link", { name: "Scores of the school" })).toHaveAttribute("href", "/scores?school=9");
    expect(screen.getByRole("button", { name: "Print" })).toBeEnabled();
    const call = fetch.mock.calls.find(([u]) => String(u).startsWith("/api/v1/classes/50/results"));
    expect(String(call?.[0])).toBe("/api/v1/classes/50/results?resultType=PERIOD&assessmentPeriodId=7");
    // S5-T09: each student's report book, the publication state
    expect(await screen.findByRole("link", { name: "Report book of សុខ" })).toHaveAttribute("href",
      "/scores/students/s1/report-book?year=3&type=PERIOD&class=50&period=7&school=9");
    expect(screen.getByTestId("publication")).toHaveTextContent("Not published yet");
  });

  it("says when nothing is calculated yet", async () => {
    stub({ ...LIST, calculatedAt: null, rows: [] });
    renderWithProviders(<RankingView classId="50" target={{ type: "YEAR" }} />);
    expect(await screen.findByText("Results have not been calculated yet.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Print" })).toBeDisabled();
    expect(screen.queryByRole("button", { name: "Publish" })).not.toBeInTheDocument();
  });

  it("uses Khmer digits and Khmer mentions on Khmer screens", async () => {
    stub(LIST);
    renderWithProviders(<RankingView classId="50" target={{ type: "SEMESTER", semesterId: "5" }} />, "km");
    expect(await screen.findAllByText("២ / ៤")).toHaveLength(2);
    expect(screen.getByText("៤៥.៥០")).toBeInTheDocument();
    expect(screen.getByText(/និទ្ទេស 1/)).toBeInTheDocument();
  });

  it("shows the server's message when the list cannot be read", async () => {
    routeFetch([
      ["GET", "/api/v1/me", () => json(200, DIRECTOR)],
      ["GET", "/api/v1/classes/50", () => json(404, { code: "NOT_FOUND", detail: "x" })],
      ["GET", "/api/v1/classes/50/results", () => json(403, { code: "FORBIDDEN", detail: "Not allowed." })],
    ]);
    renderWithProviders(<RankingView classId="50" target={{ type: "PERIOD", periodId: "7" }} />);
    expect(await screen.findByText("Not allowed.")).toBeInTheDocument();
  });

  it("lets the director publish the class's result after a confirmation", async () => {
    let published = false;
    const fetch = stub(LIST, DIRECTOR, [
      ["POST", "/api/v1/classes/50/results/publish", () => {
        published = true;
        return json(200, { classId: "50", resultType: "PERIOD", periodId: "7", semesterId: null,
          publishedAt: "2026-12-09T03:00:00Z", publishCount: 1, students: 4 });
      }],
    ]);
    renderWithProviders(<RankingView classId="50" target={{ type: "PERIOD", periodId: "7" }} />);
    await userEvent.click(await screen.findByRole("button", { name: "Publish" }));
    await userEvent.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Publish" }));
    expect(await screen.findByText("Results published.")).toBeInTheDocument();
    expect(published).toBe(true);
    const body = fetch.mock.calls.find(([u, i]) => String(u) === "/api/v1/classes/50/results/publish"
      && (i as RequestInit).method === "POST")?.[1] as RequestInit;
    expect(JSON.parse(String(body.body))).toEqual({ resultType: "PERIOD", assessmentPeriodId: "7" });
  });

  it("once published: no comment editing and no publish button", async () => {
    stub({ ...LIST, publishedAt: "2026-12-09T03:00:00Z", rows: [{ ...LIST.rows[0], teacherComment: "ល្អ" }] }, TEACHER);
    renderWithProviders(<RankingView classId="50" target={{ type: "PERIOD", periodId: "7" }} />);
    expect(await screen.findByText("Published 09/12/2026")).toBeInTheDocument();
    expect(screen.getByTestId("comment-1")).toHaveTextContent("ល្អ");
    await screen.findByRole("link", { name: "Back to the class" });
    expect(screen.queryByRole("button", { name: /Comment for/ })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Publish" })).not.toBeInTheDocument();
  });

  it("lets the homeroom teacher write a comment for a student", async () => {
    const fetch = stub(LIST, TEACHER, [
      ["PATCH", "/api/v1/student-results/r2/comment", (b) =>
        json(200, { resultId: "r2", teacherComment: (b as { teacherComment: string }).teacherComment.trim() })],
    ]);
    renderWithProviders(<RankingView classId="50" target={{ type: "PERIOD", periodId: "7" }} />);
    expect(await screen.findByRole("link", { name: "Back to the class" })).toHaveAttribute("href", "/scores/classes/50");
    expect(screen.queryByRole("button", { name: "Publish" })).not.toBeInTheDocument();
    await userEvent.click(await screen.findByRole("button", { name: "Comment for ចាន់" }));
    const dialog = await screen.findByRole("dialog");
    await userEvent.type(within(dialog).getByLabelText("Comment"), " Works hard ");
    await userEvent.click(within(dialog).getByRole("button", { name: "Save" }));
    await waitFor(() => expect(screen.getByTestId("comment-2")).toHaveTextContent("Works hard"));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    // the list is updated in place, not read again
    expect(fetch.mock.calls.filter(([u]) => String(u).startsWith("/api/v1/classes/50/results")).length).toBe(1);
  });

  it("makes one PDF of the class's report books in the background, then offers the download", async () => {
    let polls = 0;
    stub(LIST, DIRECTOR, [
      ["POST", "/api/v1/classes/50/report-books/pdf", () => json(202, { jobId: "77" })],
      ["GET", "/api/v1/jobs/77", () => json(200, {
        id: "77", type: "REPORT_BOOK_PDF", status: ++polls > 1 ? "SUCCEEDED" : "RUNNING", progress: 50,
        progressMessage: null, result: null, resultFileId: polls > 1 ? "900" : null, error: null,
        createdAt: "2026-12-09T03:00:00Z", finishedAt: null,
      })],
    ]);
    renderWithProviders(<RankingView classId="50" target={{ type: "PERIOD", periodId: "7" }} />);
    await userEvent.click(await screen.findByRole("button", { name: "Report books (PDF)" }));
    expect(await screen.findByRole("button", { name: "Making the PDF…" })).toBeDisabled();
    expect(await screen.findByRole("button", { name: "Download report books" }, { timeout: 3000 })).toBeEnabled();
  });
});
