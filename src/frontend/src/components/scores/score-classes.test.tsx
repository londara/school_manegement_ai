// req: S4-T06, NFR-USE-03 — "Scores": the teacher's classes open the class's test list (homeroom first).
import { screen, within } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { GRADES } from "../classes/fixtures";
import { ScoreClasses } from "./score-classes";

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

describe("ScoreClasses", () => {
  it("links each class to its tests, homeroom first", async () => {
    routes(() => json(200, HOME));
    renderWithProviders(<ScoreClasses />);
    const links = within(await screen.findByRole("list", { name: "Scores" })).getAllByRole("link");
    expect(links.map((l) => l.getAttribute("href"))).toEqual(["/scores/classes/50", "/scores/classes/51"]);
    expect(within(links[0]).getByText("Homeroom")).toBeInTheDocument();
    expect(within(links[0]).getByText("Enter scores")).toBeInTheDocument();
  });

  it("uses Khmer digits on Khmer screens", async () => {
    routes(() => json(200, HOME));
    renderWithProviders(<ScoreClasses />, "km");
    expect(await screen.findByText(/៤០/)).toBeInTheDocument();
  });

  it("says when the teacher has no class", async () => {
    routes(() => json(200, { academicYearId: "3", classes: [] }));
    renderWithProviders(<ScoreClasses />);
    expect(await screen.findByText(/You have no classes in this school year yet/)).toBeInTheDocument();
  });

  it("shows the server's message when the classes cannot be read", async () => {
    routes(() => json(500, { code: "INTERNAL_ERROR", detail: "Something went wrong." }));
    renderWithProviders(<ScoreClasses />);
    expect(await screen.findByText("Something went wrong.")).toBeInTheDocument();
  });
});
