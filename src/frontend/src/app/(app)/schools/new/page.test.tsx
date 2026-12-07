// req: S1-T15, FR-ORG-001, API-SCH-03 (super admin creates schools)
import { screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import NewSchoolPage from "./page";

vi.mock("@/components/app/school-form", () => ({
  SchoolForm: ({ school }: { school?: object }) => <p>{school ? "edit" : "create"} form</p>,
}));

describe("New school page", () => {
  it("shows the empty school form", () => {
    renderWithProviders(<NewSchoolPage />);
    expect(screen.getByRole("heading", { level: 1, name: "New school" })).toBeInTheDocument();
    expect(screen.getByText("create form")).toBeInTheDocument();
  });
});
