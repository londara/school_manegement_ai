// req: FR-ADM-004, API-STF-03 (new staff member)
import { screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { meWith } from "../../fixtures";
import NewStaffPage from "./page";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace: vi.fn(), push: vi.fn(), back: vi.fn() }),
  useSearchParams: () => new URLSearchParams(),
  usePathname: () => "/staff/new",
}));
vi.mock("@/components/people/staff-form", () => ({
  StaffForm: ({ schoolId }: { schoolId: string }) => <p>new staff form for school {schoolId}</p>,
}));

describe("New staff page", () => {
  it("opens the form for the user's school", async () => {
    routeFetch([["GET", "/api/v1/me", () => json(200, meWith(["STAFF_MANAGE"]))]]);
    renderWithProviders(<NewStaffPage />);
    expect(screen.getByRole("heading", { level: 1, name: "New staff member" })).toBeInTheDocument();
    expect(await screen.findByText("new staff form for school 1")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back" })).toHaveAttribute("href", "/staff");
  });
});
