// req: FR-ADM-004, API-STF-07 (staff Excel import as a background job, error report)
import { screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { meWith } from "../../fixtures";
import StaffImportPage from "./page";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace: vi.fn(), push: vi.fn(), back: vi.fn() }),
  useSearchParams: () => new URLSearchParams("school=9"),
  usePathname: () => "/staff/import",
}));
// The upload and job flow has its own tests; here only what the page passes to it matters.
vi.mock("@/components/people/import-panel", () => ({
  ImportPanel: (p: { startPath: string; templatePath: string; resultKeys: string[] }) =>
    <p>start {p.startPath} template {p.templatePath} results {p.resultKeys.join(",")}</p>,
}));

describe("Staff import page", () => {
  it("imports into the chosen school and keeps ?school= on the back link", async () => {
    routeFetch([["GET", "/api/v1/me", () => json(200, meWith(["STAFF_MANAGE"]))]]);
    renderWithProviders(<StaffImportPage />);
    expect(screen.getByRole("heading", { level: 1, name: "Import staff from Excel" })).toBeInTheDocument();
    expect(await screen.findByText("start /api/v1/schools/9/staff/import template /api/v1/staff/import-template results staff"))
      .toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back" })).toHaveAttribute("href", "/staff?school=9");
  });
});
