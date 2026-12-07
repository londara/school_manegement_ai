// req: FR-STU-003 (Excel import + error report), API-STU-12, API-STF-07, FR-OPS-002 (job progress)
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Job } from "@/lib/types";
import { ImportPanel } from "./import-panel";

const XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
const file = () => new File(["xlsx"], "students.xlsx", { type: XLSX });

const job = (over: Partial<Job>): Job => ({
  id: "j1", type: "STUDENT_IMPORT", status: "SUCCEEDED", progress: 100, progressMessage: null, result: null,
  resultFileId: null, error: null, createdAt: "2026-12-01T08:00:00Z", finishedAt: "2026-12-01T08:00:05Z", ...over,
});

const panel = () => (
  <ImportPanel templatePath="/api/v1/students/import-template" startPath="/api/v1/schools/1/students/import"
    extraBody={{ confirmDuplicates: false }} resultKeys={["students", "guardians", "enrollments"]} listKey="students" />
);

describe("ImportPanel", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("uploads, starts the job and shows the counts when it succeeds", async () => {
    const fetch = routeFetch([
      ["POST", "/api/v1/files/uploads", () => json(201, { id: "77", fileName: "students.xlsx", contentType: XLSX, sizeBytes: 4, purpose: "IMPORT" })],
      ["POST", "/api/v1/schools/1/students/import", () => json(202, { jobId: "j1" })],
      ["GET", "/api/v1/jobs/j1", () => json(200, job({ result: { students: 120, guardians: 95, enrollments: 118 } }))],
    ]);
    renderWithProviders(panel());
    const ui = userEvent.setup();
    expect(screen.getByRole("button", { name: "Start import" })).toBeDisabled();
    await ui.upload(screen.getByLabelText(/Excel file/), file());
    await ui.click(screen.getByRole("button", { name: "Start import" }));

    expect(await screen.findByText("Import finished.")).toBeInTheDocument();
    expect(screen.getByTestId("result-students")).toHaveTextContent("120");
    expect(screen.getByTestId("result-guardians")).toHaveTextContent("95");
    expect(screen.getByTestId("result-enrollments")).toHaveTextContent("118");
    const start = fetch.mock.calls.find(([u]) => u === "/api/v1/schools/1/students/import")!;
    expect(JSON.parse(String(start[1]!.body))).toEqual({ fileId: 77, confirmDuplicates: false });
    expect(screen.getByRole("button", { name: "Import another file" })).toBeInTheDocument();
  });

  it("shows the failure and downloads the error report through the file link", async () => {
    const fetch = routeFetch([
      ["POST", "/api/v1/files/uploads", () => json(201, { id: "77", fileName: "students.xlsx", contentType: XLSX, sizeBytes: 4, purpose: "IMPORT" })],
      ["POST", "/api/v1/schools/1/students/import", () => json(202, { jobId: "j1" })],
      ["GET", "/api/v1/jobs/j1", () => json(200, job({
        status: "FAILED",
        resultFileId: "88",
        error: { code: "IMPORT_ROW_ERRORS", message: "3 rows have problems. Nothing was imported." },
      }))],
      ["GET", "/api/v1/files/88", () => json(200, { downloadUrl: "#report" })],
    ]);
    renderWithProviders(panel());
    const ui = userEvent.setup();
    await ui.upload(screen.getByLabelText(/Excel file/), file());
    await ui.click(screen.getByRole("button", { name: "Start import" }));

    expect(await screen.findByText("3 rows have problems. Nothing was imported.")).toBeInTheDocument();
    expect(screen.getByText("Import failed.")).toBeInTheDocument();
    await ui.click(screen.getByRole("button", { name: "Download error report" }));
    await waitFor(() => expect(fetch.mock.calls.some(([u]) => u === "/api/v1/files/88")).toBe(true));
  });

  it("refuses a file that is not .xlsx before uploading", async () => {
    const fetch = routeFetch([]);
    renderWithProviders(panel());
    const ui = userEvent.setup({ applyAccept: false });
    await ui.upload(screen.getByLabelText(/Excel file/), new File(["a,b"], "students.csv", { type: "text/csv" }));
    expect(await screen.findByText("Please choose an Excel file (.xlsx).")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Start import" })).toBeDisabled();
    expect(fetch).not.toHaveBeenCalled();
  });
});
