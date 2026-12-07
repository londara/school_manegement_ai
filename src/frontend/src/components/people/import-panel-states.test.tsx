// req: FR-STU-003, FR-OPS-002 (job progress), API-STF-07 — progress, upload errors, size limit, restart.
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Job } from "@/lib/types";
import { ImportPanel } from "./import-panel";

const XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
const UPLOADED = { id: "77", fileName: "staff.xlsx", contentType: XLSX, sizeBytes: 4, purpose: "IMPORT" };
const job = (over: Partial<Job>): Job => ({
  id: "j2", type: "STAFF_IMPORT", status: "RUNNING", progress: 40, progressMessage: "Row 40 of 100", result: null,
  resultFileId: null, error: null, createdAt: "2026-12-01T08:00:00Z", finishedAt: null, ...over,
});

const panel = () => (
  <ImportPanel templatePath="/api/v1/staff/import-template" startPath="/api/v1/schools/1/staff/import"
    resultKeys={["staff"]} listKey="staff" />
);

describe("ImportPanel states", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("shows progress while running, then the result, and can start again", async () => {
    let polls = 0;
    routeFetch([
      ["POST", "/api/v1/files/uploads", () => json(201, UPLOADED)],
      ["POST", "/api/v1/schools/1/staff/import", () => json(202, { jobId: "j2" })],
      ["GET", "/api/v1/jobs/j2", () => json(200, ++polls === 1 ? job({}) : job({ status: "SUCCEEDED", progress: 100, result: { staff: 12 } }))],
    ]);
    renderWithProviders(panel());
    const ui = userEvent.setup();
    await ui.upload(screen.getByLabelText(/Excel file/), new File(["x"], "staff.xlsx", { type: XLSX }));
    await ui.click(screen.getByRole("button", { name: "Start import" }));

    expect(await screen.findByText("Row 40 of 100")).toBeInTheDocument();
    expect(screen.getByRole("progressbar")).toHaveAttribute("aria-valuenow", "40");
    expect(screen.getByRole("button", { name: "Start import" })).toBeDisabled();

    expect(await screen.findByTestId("result-staff", {}, { timeout: 3000 })).toHaveTextContent("12");
    await ui.click(screen.getByRole("button", { name: "Import another file" }));
    expect(screen.getByLabelText(/Excel file/)).toHaveValue("");
    expect(screen.getByRole("button", { name: "Start import" })).toBeDisabled();
  });

  it("shows a failure without an error report", async () => {
    routeFetch([
      ["POST", "/api/v1/files/uploads", () => json(201, UPLOADED)],
      ["POST", "/api/v1/schools/1/staff/import", () => json(202, { jobId: "j2" })],
      ["GET", "/api/v1/jobs/j2", () => json(200, job({ status: "FAILED", error: { code: "INTERNAL_ERROR", message: "The import stopped." } }))],
    ]);
    renderWithProviders(panel());
    const ui = userEvent.setup();
    await ui.upload(screen.getByLabelText(/Excel file/), new File(["x"], "staff.xlsx", { type: XLSX }));
    await ui.click(screen.getByRole("button", { name: "Start import" }));
    expect(await screen.findByText("The import stopped.")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Download error report" })).not.toBeInTheDocument();
  });

  it("shows an upload rejected by the server", async () => {
    routeFetch([["POST", "/api/v1/files/uploads", () =>
      json(400, { code: "FILE_REJECTED", detail: "This file could not be read." })]]);
    renderWithProviders(panel());
    const ui = userEvent.setup();
    await ui.upload(screen.getByLabelText(/Excel file/), new File(["x"], "staff.xlsx", { type: XLSX }));
    await ui.click(screen.getByRole("button", { name: "Start import" }));
    expect(await screen.findByText("This file could not be read.")).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole("button", { name: "Start import" })).toBeEnabled());
  });

  it("refuses a file over 10 MB", async () => {
    const fetch = routeFetch([]);
    renderWithProviders(panel());
    const big = new File(["x"], "big.xlsx", { type: XLSX });
    Object.defineProperty(big, "size", { value: 11 * 1024 * 1024 });
    await userEvent.setup().upload(screen.getByLabelText(/Excel file/), big);
    expect(await screen.findByText("The file is larger than 10 MB.")).toBeInTheDocument();
    expect(fetch).not.toHaveBeenCalled();
  });
});
