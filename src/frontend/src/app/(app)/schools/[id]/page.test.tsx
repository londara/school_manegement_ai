// req: S1-T15, FR-ORG-001, API-SCH-02 (details in scope), API-SCH-04 (edit with version)
import { screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { School } from "@/lib/types";
import { meWith, SUPER_ADMIN } from "../../fixtures";
import SchoolPage from "./page";

vi.mock("next/navigation", () => ({ useParams: () => ({ id: "9" }) }));
// The form has its own tests; here only what the page passes to it matters.
vi.mock("@/components/app/school-form", () => ({
  SchoolForm: ({ school, readOnly }: { school: School; readOnly?: boolean }) =>
    <p>form {school.emisCode} v{school.version} {readOnly ? "read-only" : "editable"}</p>,
}));

const SCHOOL: School = {
  id: "9", emisCode: "120101", nameKh: "វិទ្យាល័យ ក", nameEn: "High School A", districtId: "101", provinceId: "1",
  communeId: null, village: null, phone: null, email: null, active: true, levelIds: ["3"], version: 4,
};

describe("School page", () => {
  it("lets SCHOOL_MANAGE edit the school", async () => {
    routeFetch([
      ["GET", "/api/v1/me", () => json(200, SUPER_ADMIN)],
      ["GET", "/api/v1/schools/9", () => json(200, SCHOOL)],
    ]);
    renderWithProviders(<SchoolPage />);
    expect(await screen.findByRole("heading", { level: 1, name: "វិទ្យាល័យ ក" })).toBeInTheDocument();
    expect(screen.getByText("High School A")).toBeInTheDocument();
    expect(await screen.findByText("form 120101 v4 editable")).toBeInTheDocument();
    expect(screen.queryByText(/Only the super admin can change schools/)).not.toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back" })).toHaveAttribute("href", "/schools");
  });

  it("shows the school read-only with a hint to others", async () => {
    routeFetch([
      ["GET", "/api/v1/me", () => json(200, meWith(["REPORT_VIEW_DISTRICT"]))],
      ["GET", "/api/v1/schools/9", () => json(200, { ...SCHOOL, nameEn: null })],
    ]);
    renderWithProviders(<SchoolPage />);
    expect(await screen.findByText("You can view this school. Only the super admin can change schools.")).toBeInTheDocument();
    expect(screen.getByText("form 120101 v4 read-only")).toBeInTheDocument();
  });

  it("shows the server message when the school cannot be loaded", async () => {
    routeFetch([
      ["GET", "/api/v1/me", () => json(200, SUPER_ADMIN)],
      ["GET", "/api/v1/schools/9", () => json(404, { code: "NOT_FOUND", detail: "This school does not exist." })],
    ]);
    renderWithProviders(<SchoolPage />);
    expect(await screen.findByText("This school does not exist.")).toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 1, name: "School details" })).toBeInTheDocument();
  });
});
