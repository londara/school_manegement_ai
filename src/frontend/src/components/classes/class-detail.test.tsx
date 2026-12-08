// req: FR-CLS-001..004, FR-CLS-006, API-CLS-03, S3-T08 — header counts, read-only for teachers, tabs.
import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { ClassDetailView } from "./class-detail";
import { CLASS, me, reference, STUDENT } from "./fixtures";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace: vi.fn(), push: vi.fn(), back: vi.fn() }),
  useSearchParams: () => new URLSearchParams(),
  usePathname: () => "/classes/50",
}));

const DETAIL = { ...CLASS, gradeId: 10, trackId: "1", room: "12", students: 40, girls: 21, homeroomName: "សុខ ដារា" };

const routes = (permissions: string[], detail: () => Response = () => json(200, DETAIL)) => routeFetch([
  ...reference,
  ["GET", "/api/v1/me", () => json(200, me(permissions))],
  ["GET", "/api/v1/classes/50", detail],
  ["GET", "/api/v1/classes/50/students", () => json(200, [STUDENT])],
  ["GET", "/api/v1/classes/50/teaching-assignments", () => json(200, [
    { subjectId: "1", subjectCode: "KHM", nameKh: "ភាសាខ្មែរ", nameEn: "Khmer", staffId: "31", staffName: "សុខ ដារា" },
  ])],
]);

describe("ClassDetailView", () => {
  it("shows the header with grade, track, shift, room and counts", async () => {
    routes(["CLASS_MANAGE", "STUDENT_VIEW"]);
    renderWithProviders(<ClassDetailView id="50" />);
    expect(await screen.findByRole("heading", { name: "7A" })).toBeInTheDocument();
    expect(await screen.findByText("Grade 10 · Science · Morning · Room 12")).toBeInTheDocument();
    expect(screen.getByText("40 students")).toBeInTheDocument();
    expect(screen.getByText("21 girls")).toBeInTheDocument();
    expect(screen.getByText("Homeroom teacher: សុខ ដារា")).toBeInTheDocument();
    expect(await screen.findByRole("button", { name: "Edit" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back" })).toHaveAttribute("href", "/classes");
    expect(screen.queryByText("You can view this class but not change it.")).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Take attendance" })).not.toBeInTheDocument();
  });

  it("links to today's attendance sheet for users who take attendance (S3-T08)", async () => {
    routes(["STUDENT_VIEW", "ATTENDANCE_TAKE"]);
    renderWithProviders(<ClassDetailView id="50" />);
    expect(await screen.findByRole("link", { name: "Take attendance" }))
      .toHaveAttribute("href", expect.stringMatching(/^\/attendance\/classes\/50\?date=\d{4}-\d{2}-\d{2}$/));
  });

  it("is read-only without CLASS_MANAGE and switches tabs", async () => {
    routes(["STUDENT_VIEW"]);
    renderWithProviders(<ClassDetailView id="50" />);
    expect(await screen.findByText("You can view this class but not change it.")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Edit" })).not.toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back" })).toHaveAttribute("href", "/teaching");
    expect(await screen.findByText("កែវ ស្រីនាង")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Enroll students" })).not.toBeInTheDocument();

    await userEvent.setup().click(screen.getByRole("tab", { name: "Teachers" }));
    expect(await screen.findByText("Khmer")).toBeInTheDocument();
    expect(screen.getByRole("tab", { name: "Teachers" })).toHaveAttribute("aria-selected", "true");
  });

  it("shows the error when the class cannot be loaded", async () => {
    routes(["STUDENT_VIEW"], () => json(404, { code: "NOT_FOUND", detail: "Class not found." }));
    renderWithProviders(<ClassDetailView id="50" />);
    expect(await screen.findByText("Class not found.")).toBeInTheDocument();
  });
});
