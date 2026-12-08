// req: S4-T08, API-SCO-05, FR-OPS-002 — Excel import on the score sheet: template of this sheet, upload and job,
// the counts, the sheet reloaded with the imported scores; hidden while unsaved changes or when read-only.
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Job, ScoreRow, ScoreSheet } from "@/lib/types";
import { ScoreSheetView } from "./score-sheet";

const download = vi.hoisted(() => vi.fn());
vi.mock("@/hooks/use-jobs", async (original) => ({
  ...(await original<typeof import("@/hooks/use-jobs")>()),
  downloadTemplate: download,
}));

const XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
const row = (id: string, nameKh: string, score: number | null = null, isAbsent = false): ScoreRow =>
  ({ enrollmentId: id, studentId: `s${id}`, studentCode: `C${id}`, nameKh, nameLatin: null, gender: "F", score, isAbsent });

const SHEET: ScoreSheet = {
  classId: "50", className: "7A", gradeId: 7, periodId: "7", periodNameKh: "ខែធ្នូ", periodNameEn: "December test",
  subjectId: "3", subjectCode: "MATH", subjectNameKh: "គណិតវិទ្យា", subjectNameEn: "Mathematics", maxScore: 50,
  decimals: 2, locked: false, version: null, enteredAt: null, updatedAt: null, editable: true, notEditable: null,
  students: [row("1", "សុខ ដារា"), row("2", "ចាន់ វិបុល")], entered: 0, absent: 0,
};
const IMPORTED: ScoreSheet = {
  ...SHEET, version: 0, enteredAt: "2026-12-08T03:00:00Z", updatedAt: "2026-12-08T03:00:00Z", entered: 1, absent: 1,
  students: [row("1", "សុខ ដារា", 41), row("2", "ចាន់ វិបុល", null, true)],
};
const job = (over: Partial<Job>): Job => ({
  id: "j9", type: "SCORE_IMPORT", status: "SUCCEEDED", progress: 100, progressMessage: null,
  result: { rows: 2, scores: 1, absent: 1 }, resultFileId: null, error: null, createdAt: "2026-12-08T03:00:00Z",
  finishedAt: "2026-12-08T03:00:01Z", ...over,
});

describe("Score sheet Excel import", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
    download.mockReset();
  });

  it("downloads this sheet's template, imports a file and shows the imported scores", async () => {
    let imported = false;
    const fetch = routeFetch([
      ["GET", "/api/v1/auth/csrf", () => json(200, { token: "t" })],
      ["GET", "/api/v1/classes/50/scores", () => json(200, imported ? IMPORTED : SHEET)],
      ["POST", "/api/v1/files/uploads", () => json(201, { id: "77", fileName: "s.xlsx", contentType: XLSX, sizeBytes: 4, purpose: "IMPORT_UPLOAD" })],
      ["POST", "/api/v1/classes/50/scores/import", () => { imported = true; return json(202, { jobId: "j9" }); }],
      ["GET", "/api/v1/jobs/j9", () => json(200, job({}))],
    ]);
    const ui = userEvent.setup();
    renderWithProviders(<ScoreSheetView classId="50" periodId="7" subjectId="3" />);

    await ui.click(await screen.findByRole("button", { name: "Import from Excel" }));
    expect(screen.getByRole("button", { name: "Hide Excel import" })).toHaveAttribute("aria-expanded", "true");
    expect(screen.getByText(/The template lists the students of this class/)).toBeInTheDocument();
    await ui.click(screen.getByRole("button", { name: "Download template" }));
    expect(download).toHaveBeenCalledWith("/api/v1/classes/50/scores/import-template?assessmentPeriodId=7&subjectId=3");

    await ui.upload(screen.getByLabelText(/Excel file/), new File(["x"], "s.xlsx", { type: XLSX }));
    await ui.click(screen.getByRole("button", { name: "Start import" }));

    expect(await screen.findByTestId("result-scores")).toHaveTextContent("1");
    expect(screen.getByTestId("result-absent")).toHaveTextContent("1");
    const start = fetch.mock.calls.find((c) => String(c[0]).endsWith("/scores/import"))!;
    expect(JSON.parse(String((start[1] as RequestInit).body))).toEqual({ fileId: 77, assessmentPeriodId: 7, subjectId: 3 });
    // the sheet is read again and shows what the file brought
    await waitFor(() => expect(screen.getByRole("textbox", { name: "Score of សុខ ដារា" })).toHaveValue("41"));
    expect(screen.getByRole("button", { name: "ចាន់ វិបុល was absent" })).toHaveAttribute("aria-pressed", "true");
    // the success message stays while the sheet below reloads
    expect(screen.getByText("Import finished.")).toBeInTheDocument();
  });

  it("asks to save the screen's changes first", async () => {
    routeFetch([["GET", "/api/v1/classes/50/scores", () => json(200, SHEET)]]);
    const ui = userEvent.setup();
    renderWithProviders(<ScoreSheetView classId="50" periodId="7" subjectId="3" />);

    await ui.type(await screen.findByRole("textbox", { name: "Score of សុខ ដារា" }), "30");
    await ui.click(screen.getByRole("button", { name: "Import from Excel" }));
    expect(screen.getByTestId("import-unsaved")).toHaveTextContent("Save or undo your changes");
    expect(screen.queryByLabelText(/Excel file/)).not.toBeInTheDocument();

    await ui.clear(screen.getByRole("textbox", { name: "Score of សុខ ដារា" }));
    expect(screen.getByLabelText(/Excel file/)).toBeInTheDocument();
  });

  it("is not offered on a locked sheet", async () => {
    routeFetch([["GET", "/api/v1/classes/50/scores", () =>
      json(200, { ...SHEET, locked: true, editable: false, notEditable: "PERIOD_LOCKED" })]]);
    renderWithProviders(<ScoreSheetView classId="50" periodId="7" subjectId="3" />);
    expect(await screen.findByTestId("not-editable")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Import from Excel" })).not.toBeInTheDocument();
  });
});
