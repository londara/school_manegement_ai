// req: NFR-USE-03 (teacher home), S3-T08 (take attendance from My classes), API-CLS-12 (/me/teaching: homeroom first, NO_CURRENT_YEAR, empty)
import { screen, within } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { TeacherHome as Home } from "@/lib/types";
import { GRADES } from "./fixtures";
import { TeacherHome } from "./teacher-home";

const YEARS = { items: [{ id: "3", name: "2026-2027", startDate: "2026-11-01", endDate: "2027-08-31", current: true }] };
const HOME: Home = {
  academicYearId: "3",
  classes: [
    { classId: "51", className: "7B", gradeId: 7, schoolId: "9", homeroom: false, students: 38,
      subjects: [{ subjectId: "2", nameKh: "គណិតវិទ្យា", nameEn: "Mathematics" }] },
    { classId: "50", className: "7A", gradeId: 7, schoolId: "9", homeroom: true, students: 40,
      subjects: [{ subjectId: "1", nameKh: "ភាសាខ្មែរ", nameEn: "Khmer" }, { subjectId: "2", nameKh: "គណិតវិទ្យា", nameEn: "Mathematics" }] },
  ],
};

const routes = (respond: () => Response) => routeFetch([
  ["GET", "/api/v1/academic-years", () => json(200, YEARS)],
  ["GET", "/api/v1/grades", () => json(200, GRADES)],
  ["GET", "/api/v1/tracks", () => json(200, [])],
  ["GET", "/api/v1/me/teaching", respond],
]);

describe("TeacherHome", () => {
  it("shows one card per class, homeroom first, linking to the class", async () => {
    routes(() => json(200, HOME));
    renderWithProviders(<TeacherHome />);
    const list = within(await screen.findByRole("list", { name: "My classes" }));
    const cards = list.getAllByRole("link").filter((l) => l.textContent !== "Take attendance");
    expect(cards).toHaveLength(2);
    expect(cards[0]).toHaveAttribute("href", "/classes/50");
    expect(within(cards[0]).getByText("Homeroom")).toBeInTheDocument();
    expect(within(cards[0]).getByText("40 students")).toBeInTheDocument();
    expect(within(cards[0]).getByText("Khmer")).toBeInTheDocument();
    expect(cards[1]).toHaveAttribute("href", "/classes/51");
    expect(within(cards[1]).queryByText("Homeroom")).not.toBeInTheDocument();
    expect(await screen.findByText("School year 2026-2027")).toBeInTheDocument();
    // S3-T08: each class also opens today's attendance sheet in one tap
    const take = list.getAllByRole("link", { name: "Take attendance" });
    expect(take.map((l) => l.getAttribute("href"))).toEqual([
      expect.stringMatching(/^\/attendance\/classes\/50\?date=\d{4}-\d{2}-\d{2}$/),
      expect.stringMatching(/^\/attendance\/classes\/51\?date=\d{4}-\d{2}-\d{2}$/),
    ]);
  });

  it("uses Khmer digits on Khmer screens", async () => {
    routes(() => json(200, HOME));
    renderWithProviders(<TeacherHome />, "km");
    expect(await screen.findByText("សិស្ស ៤០ នាក់")).toBeInTheDocument();
  });

  it("shows an empty state when the teacher has no classes", async () => {
    routes(() => json(200, { academicYearId: "3", classes: [] }));
    renderWithProviders(<TeacherHome />);
    expect(await screen.findByText(/You have no classes in this school year yet/)).toBeInTheDocument();
  });

  it("shows a friendly message when no year is current", async () => {
    routes(() => json(409, { code: "NO_CURRENT_YEAR", detail: "No current academic year." }));
    renderWithProviders(<TeacherHome />);
    expect(await screen.findByText(/No school year has been set as current yet/)).toBeInTheDocument();
  });
});
