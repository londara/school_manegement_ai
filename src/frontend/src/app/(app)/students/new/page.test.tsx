// req: FR-STU-001, API-STU-03 (new student)
import { screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { meWith } from "../../fixtures";
import NewStudentPage from "./page";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace: vi.fn(), push: vi.fn(), back: vi.fn() }),
  useSearchParams: () => new URLSearchParams("school=9"),
  usePathname: () => "/students/new",
}));
vi.mock("@/components/people/student-form", () => ({
  StudentForm: ({ schoolId }: { schoolId: string }) => <p>new student form for school {schoolId}</p>,
}));

describe("New student page", () => {
  it("opens the form for the chosen school", async () => {
    routeFetch([["GET", "/api/v1/me", () => json(200, meWith(["STUDENT_EDIT"]))]]);
    renderWithProviders(<NewStudentPage />);
    expect(screen.getByRole("heading", { level: 1, name: "New student" })).toBeInTheDocument();
    expect(await screen.findByText("new student form for school 9")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back" })).toHaveAttribute("href", "/students?school=9");
  });
});
