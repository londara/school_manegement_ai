// req: S4-T06, FR-SCO-005, BR-034 — one class: the tests by semester with the school's lock, then the subjects
// with how many scores are in.
import { screen, within } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { AssessmentPeriod, ClassDetail, ScoreOverview } from "@/lib/types";
import { ScoreClassView } from "./score-class";

const CLASS: ClassDetail = {
  id: "50", schoolId: "9", academicYearId: "3", name: "7A", gradeId: 7, trackId: null, shift: "MORNING",
  homeroomId: null, homeroomName: null, room: null, students: 40, girls: 20, version: 1,
};
const PERIODS: AssessmentPeriod[] = [
  { id: "8", semesterId: "5", periodType: "SEMESTER_EXAM", month: null, nameKh: "ប្រឡងឆមាសទី១", nameEn: "Semester 1 exam",
    sortOrder: 2, locked: false },
  { id: "7", semesterId: "5", periodType: "MONTHLY_TEST", month: 12, nameKh: "ប្រឡងខែធ្នូ", nameEn: "December test",
    sortOrder: 1, locked: true },
];
const OVERVIEW: ScoreOverview = {
  classId: "50", className: "7A", periodId: "7", locked: true, students: 40, completeSubjects: 1,
  subjects: [
    { subjectId: "3", subjectCode: "MATH", subjectNameKh: "គណិតវិទ្យា", subjectNameEn: "Mathematics", maxScore: 50,
      coefficient: 2, countedInAverage: true, entered: 38, absent: 2, missing: 0, complete: true, updatedAt: null },
    { subjectId: "4", subjectCode: "KHM", subjectNameKh: "ភាសាខ្មែរ", subjectNameEn: "Khmer", maxScore: 50,
      coefficient: 2, countedInAverage: true, entered: 12, absent: 0, missing: 28, complete: false, updatedAt: null },
  ],
};

const stub = (periods = PERIODS, overview: () => Response = () => json(200, OVERVIEW)) => routeFetch([
  ["GET", "/api/v1/classes/50", () => json(200, CLASS)],
  ["GET", "/api/v1/academic-years/3/assessment-periods", () => json(200, periods)],
  ["GET", "/api/v1/academic-years/3/semesters", () => json(200, [{ id: "5", number: 1, startDate: "2026-11-01", endDate: "2027-03-31" }])],
  ["GET", "/api/v1/classes/50/scores/overview", overview],
]);

describe("ScoreClassView", () => {
  // S5-T09: the homeroom teacher reaches the ranking list (and the comments) from the test
  it("links the homeroom teacher to the ranking and comments of the test", async () => {
    const teaching = (homeroom: boolean) => ["GET", "/api/v1/me/teaching", () => json(200, {
      academicYearId: "3",
      classes: [{ classId: "50", className: "7A", gradeId: 7, schoolId: "9", homeroom, students: 40, subjects: [] }],
    })] as Parameters<typeof routeFetch>[0][number];
    routeFetch([
      ["GET", "/api/v1/classes/50", () => json(200, CLASS)],
      ["GET", "/api/v1/academic-years/3/assessment-periods", () => json(200, PERIODS)],
      ["GET", "/api/v1/academic-years/3/semesters", () => json(200, [])],
      ["GET", "/api/v1/classes/50/scores/overview", () => json(200, OVERVIEW)],
      teaching(true),
    ]);
    const { unmount } = renderWithProviders(<ScoreClassView classId="50" periodId="7" />);
    expect(await screen.findByRole("link", { name: "Ranking and comments" }))
      .toHaveAttribute("href", "/scores/classes/50/ranking?type=PERIOD&period=7");
    unmount();
    routeFetch([
      ["GET", "/api/v1/classes/50", () => json(200, CLASS)],
      ["GET", "/api/v1/academic-years/3/assessment-periods", () => json(200, PERIODS)],
      ["GET", "/api/v1/academic-years/3/semesters", () => json(200, [])],
      ["GET", "/api/v1/classes/50/scores/overview", () => json(200, OVERVIEW)],
      teaching(false),
    ]);
    renderWithProviders(<ScoreClassView classId="50" periodId="7" />);
    await screen.findByRole("list", { name: "Choose the subject" });
    expect(screen.queryByRole("link", { name: "Ranking and comments" })).not.toBeInTheDocument();
  });

  it("lists the tests of the year by semester, in order, with the school's lock", async () => {
    const fetch = stub();
    renderWithProviders(<ScoreClassView classId="50" />);
    expect(await screen.findByRole("heading", { name: "7A" })).toBeInTheDocument();
    expect(await screen.findByRole("heading", { name: "Semester 1" })).toBeInTheDocument();
    const links = screen.getAllByRole("link");
    expect(links.map((l) => [l.textContent, l.getAttribute("href")])).toEqual([
      ["December testLocked", "/scores/classes/50?period=7"],
      ["Semester 1 exam", "/scores/classes/50?period=8"],
    ]);
    // the lock is this school's: the periods are asked for with the class's school
    const periodCall = fetch.mock.calls.find(([u]) => String(u).includes("assessment-periods?"));
    expect(String(periodCall?.[0])).toBe("/api/v1/academic-years/3/assessment-periods?schoolId=9");
  });

  it("lists the subjects of a test with how many students have a score", async () => {
    stub();
    renderWithProviders(<ScoreClassView classId="50" periodId="7" />);
    const list = await screen.findByRole("list", { name: "Choose the subject" });
    const links = within(list).getAllByRole("link");
    expect(links.map((l) => l.getAttribute("href"))).toEqual([
      "/scores/classes/50/sheet?period=7&subject=3", "/scores/classes/50/sheet?period=7&subject=4"]);
    expect(within(links[0]).getByText("40 / 40 students")).toBeInTheDocument();
    expect(within(links[0]).getByText("Complete")).toBeInTheDocument();
    expect(within(links[1]).getByText("12 / 40 students")).toBeInTheDocument();
    expect(within(links[1]).queryByText("Complete")).not.toBeInTheDocument();
    expect(screen.getByTestId("subjects-done")).toHaveTextContent("1 of 2 subjects complete");
    expect(screen.getByText("This test is locked: scores can only be viewed.")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Other test" })).toHaveAttribute("href", "/scores/classes/50");
  });

  it("uses Khmer digits on Khmer screens", async () => {
    stub();
    renderWithProviders(<ScoreClassView classId="50" periodId="7" />, "km");
    expect(await screen.findByText("១២ / ៤០ នាក់")).toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 1, name: "7A" })).toBeInTheDocument();
  });

  it("says when the year has no tests or the grade no subjects", async () => {
    stub([]);
    const first = renderWithProviders(<ScoreClassView classId="50" />);
    expect(await screen.findByText("No tests have been set for this school year yet.")).toBeInTheDocument();
    first.unmount();
    stub(PERIODS, () => json(200, { ...OVERVIEW, subjects: [], completeSubjects: 0 }));
    renderWithProviders(<ScoreClassView classId="50" periodId="8" />);
    expect(await screen.findByText("This class's grade has no curriculum subjects yet.")).toBeInTheDocument();
  });

  it("shows the server's message when the class cannot be read", async () => {
    routeFetch([["GET", "/api/v1/classes/50", () => json(404, { code: "NOT_FOUND", detail: "Class not found." })]]);
    renderWithProviders(<ScoreClassView classId="50" />);
    expect(await screen.findByText("Class not found.")).toBeInTheDocument();
  });

  it("shows the server's message when the overview cannot be read", async () => {
    stub(PERIODS, () => json(403, { code: "FORBIDDEN", detail: "Not allowed." }));
    renderWithProviders(<ScoreClassView classId="50" periodId="7" />);
    expect(await screen.findByText("Not allowed.")).toBeInTheDocument();
  });
});
