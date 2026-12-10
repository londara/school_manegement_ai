// req: FR-STU-003, API-STU-12 (student Excel import job), API-STU-13 (template), BR-001 (duplicates), API-TRF-08 (prior years)
import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import type { ReactNode } from "react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { meWith, page, SUPER_ADMIN } from "../../fixtures";
import StudentImportPage from "./page";

let search = "";
vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace: vi.fn(), push: vi.fn(), back: vi.fn() }),
  useSearchParams: () => new URLSearchParams(search),
  usePathname: () => "/students/import",
}));
// The upload and job flow has its own tests; here only what the page passes to it matters.
vi.mock("@/components/people/import-panel", () => ({
  ImportPanel: (p: {
    startPath: string; templatePath: string; extraBody: object; resultKeys: string[]; children: ReactNode; inputId?: string;
  }) => (
    <div>
      <input type="file" id={p.inputId ?? "import-file"} />
      <p>start {p.startPath}</p>
      <p>template {p.templatePath}</p>
      <p>body {JSON.stringify(p.extraBody)}</p>
      <p>results {p.resultKeys.join(",")}</p>
      {p.children}
    </div>
  ),
}));

describe("Student import page", () => {
  beforeEach(() => {
    search = "";
  });

  it("imports into the user's school; duplicates are only confirmed when the box is ticked", async () => {
    routeFetch([["GET", "/api/v1/me", () => json(200, meWith(["STUDENT_EDIT"]))]]);
    renderWithProviders(<StudentImportPage />);
    expect(screen.getByRole("heading", { level: 1, name: "Import students from Excel" })).toBeInTheDocument();
    expect(await screen.findByText("start /api/v1/schools/1/students/import")).toBeInTheDocument();
    expect(screen.getByText("template /api/v1/students/import-template")).toBeInTheDocument();
    expect(screen.getByText("results students,guardians,enrollments")).toBeInTheDocument();
    expect(screen.getByText(`body {"confirmDuplicates":false}`)).toBeInTheDocument();

    const box = screen.getByRole("checkbox", { name: "Also import rows that look like students already in the school" });
    expect(box).not.toBeChecked();
    await userEvent.setup().click(box);
    expect(screen.getByText(`body {"confirmDuplicates":true}`)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back" })).toHaveAttribute("href", "/students");
  });

  it("also imports prior years, with its own file input (E2E finds the student one by its ID)", async () => {
    routeFetch([["GET", "/api/v1/me", () => json(200, meWith(["STUDENT_EDIT"]))]]);
    renderWithProviders(<StudentImportPage />);
    expect(await screen.findByText("start /api/v1/schools/1/prior-education/import")).toBeInTheDocument();
    expect(screen.getByText("results added,replaced")).toBeInTheDocument();
    const ids = [...document.querySelectorAll("input[type=file]")].map((i) => i.id);
    expect(ids).toEqual(["import-file", "prior-import-file"]);
  });

  it("asks nationwide users for a school first", async () => {
    routeFetch([
      ["GET", "/api/v1/me", () => json(200, SUPER_ADMIN)],
      ["GET", "/api/v1/schools", () => json(200, page([]))],
    ]);
    renderWithProviders(<StudentImportPage />);
    expect(await screen.findByText("Choose…", { selector: "p" })).toBeInTheDocument();
    expect(screen.queryByText(/^start /)).not.toBeInTheDocument();
  });
});
