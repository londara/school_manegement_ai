// req: S3-T08, NFR-USE-03 — "Today": the teacher's classes open today's sheet (homeroom first).
import { screen, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { GRADES } from "../classes/fixtures";
import { TodayClasses } from "./today-classes";

const HOME = {
  academicYearId: "3",
  classes: [
    { classId: "51", className: "7B", gradeId: 7, schoolId: "9", homeroom: false, students: 38, subjects: [] },
    { classId: "50", className: "7A", gradeId: 7, schoolId: "9", homeroom: true, students: 40, subjects: [] },
  ],
};
const routes = (respond: () => Response) => routeFetch([
  ["GET", "/api/v1/grades", () => json(200, GRADES)],
  ["GET", "/api/v1/tracks", () => json(200, [])],
  ["GET", "/api/v1/me/teaching", respond],
]);

describe("TodayClasses", () => {
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(new Date("2026-12-07T23:00:00Z")); // already 8 December in Phnom Penh
  });
  afterEach(() => vi.useRealTimers());

  it("links each class to today's sheet in Cambodia time, homeroom first", async () => {
    routes(() => json(200, HOME));
    renderWithProviders(<TodayClasses />);
    const links = within(await screen.findByRole("list", { name: "Today's attendance" })).getAllByRole("link");
    expect(links.map((l) => l.getAttribute("href"))).toEqual([
      "/attendance/classes/50?date=2026-12-08", "/attendance/classes/51?date=2026-12-08"]);
    expect(within(links[0]).getByText("Homeroom")).toBeInTheDocument();
    expect(within(links[0]).getByText("40 students")).toBeInTheDocument();
    expect(screen.getByText(/08\/12\/2026/)).toBeInTheDocument();
  });

  it("uses Khmer digits on Khmer screens", async () => {
    routes(() => json(200, HOME));
    renderWithProviders(<TodayClasses />, "km");
    expect(await screen.findByText("សិស្ស ៤០ នាក់")).toBeInTheDocument();
    expect(screen.getByText(/០៨\/១២\/២០២៦/)).toBeInTheDocument();
  });

  it("explains an empty list, a missing school year and other errors", async () => {
    routes(() => json(200, { academicYearId: "3", classes: [] }));
    const { unmount } = renderWithProviders(<TodayClasses />);
    expect(await screen.findByText(/You have no classes in this school year yet/)).toBeInTheDocument();
    unmount();

    routes(() => json(409, { code: "NO_CURRENT_YEAR", detail: "No current year." }));
    const second = renderWithProviders(<TodayClasses />);
    expect(await screen.findByText(/No school year has been set as current yet/)).toBeInTheDocument();
    second.unmount();

    routes(() => json(500, { code: "INTERNAL_ERROR", detail: "Server problem." }));
    renderWithProviders(<TodayClasses />);
    expect(await screen.findByText("Server problem.")).toBeInTheDocument();
  });
});
