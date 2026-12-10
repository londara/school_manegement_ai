// req: API-RPT-06, FR-RPT-002, S7-T08 — export the report of the open area to Excel or PDF as a job, then download
import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { ReportExport } from "./report-export";

const job = (id: string, status: string, extra: Record<string, unknown> = {}) => ({
  id, type: "REPORT_EXPORT", status, progress: 50, progressMessage: null, result: null, resultFileId: null,
  error: null, createdAt: "2026-12-10T03:00:00Z", finishedAt: null, ...extra,
});
const bodyOf = (fetch: ReturnType<typeof routeFetch>, url: string) =>
  JSON.parse(String(fetch.mock.calls.find(([u, i]) => u === url && i?.method === "POST")![1]!.body));

describe("ReportExport", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("exports the district's enrollment report to Excel in the background, then offers the download", async () => {
    let polls = 0;
    const fetch = routeFetch([
      ["POST", "/api/v1/reports/enrollment/export", () => json(202, { jobId: "31" })],
      ["GET", "/api/v1/jobs/31", () => json(200, ++polls > 1
        ? job("31", "SUCCEEDED", { resultFileId: "700" }) : job("31", "RUNNING"))],
    ]);
    renderWithProviders(<ReportExport kind="enrollment" level="DISTRICT" id="1203" />);
    expect(screen.getByText(/Plain layout for now/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "Export to Excel" }));
    expect(await screen.findByRole("button", { name: "Preparing the file…" })).toBeDisabled();
    expect(await screen.findByRole("button", { name: "Download Excel" }, { timeout: 3000 })).toBeEnabled();
    expect(bodyOf(fetch, "/api/v1/reports/enrollment/export")).toEqual({ format: "XLSX", scope: "DISTRICT", id: "1203" });
    // the PDF button is separate and still ready
    expect(screen.getByRole("button", { name: "Export to PDF" })).toBeEnabled();
  });

  it("shows why a PDF of a big area was refused, and a failed job's message", async () => {
    routeFetch([
      ["POST", "/api/v1/reports/dropouts/export", (body) => {
        return (body as { format: string }).format === "PDF"
          ? json(422, { code: "REPORT_TOO_LARGE_FOR_PDF", detail: "This area has more than 300 schools, too many for a PDF." })
          : json(202, { jobId: "32" });
      }],
      ["GET", "/api/v1/jobs/32", () => json(200, job("32", "FAILED", { error: { code: "JOB_FAILED", message: "Could not export." } }))],
    ]);
    renderWithProviders(<ReportExport kind="dropouts" level="NATIONAL" id={null} />);
    await userEvent.click(screen.getByRole("button", { name: "Export to PDF" }));
    expect(await screen.findByText(/more than 300 schools/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "Export to Excel" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Could not export.");
  });
});
