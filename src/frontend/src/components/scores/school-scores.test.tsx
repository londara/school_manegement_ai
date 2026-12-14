// req: S4-T07, FR-SCO-004/005, FR-RES-001, BR-034 — director's scores page: classes with complete subjects, lock
// with a confirmation, unlock with a reason, calculation job with progress and summary, ranking links, Khmer digits.
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { AssessmentPeriod, Me, SchoolScoreOverview } from "@/lib/types";
import { GRADES } from "../classes/fixtures";
import { defaultPeriod, SchoolScoresView } from "./school-scores";

let search = new URLSearchParams();
const replace = vi.fn();
vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace, push: vi.fn() }),
  usePathname: () => "/scores",
  useSearchParams: () => search,
}));

const DIRECTOR: Me = {
  id: "7", username: "d1", displayName: "Director", phone: null, email: null, preferredLanguage: "en",
  mustChangePassword: false, permissions: ["SCORE_APPROVE", "RESULT_VIEW"],
  roles: [{ code: "SCHOOL_DIRECTOR", nameKh: "នាយក", nameEn: "Director", scopeType: "SCHOOL", scopeId: "9" }],
};
const YEARS = { items: [{ id: "3", name: "2026-2027", startDate: "2026-11-01", endDate: "2027-08-31", current: true }] };
const period = (id: string, sortOrder: number, locked: boolean, nameEn: string): AssessmentPeriod => ({
  id, semesterId: "5", periodType: "MONTHLY_TEST", month: 12, nameKh: `ប្រឡង ${id}`, nameEn, sortOrder, locked,
});
const OVERVIEW: SchoolScoreOverview = {
  schoolId: "9", periodId: "7", locked: false, completeClasses: 1,
  classes: [
    { classId: "50", className: "7A", gradeId: 7, students: 40, subjects: 6, completeSubjects: 6, complete: true },
    { classId: "51", className: "7B", gradeId: 7, students: 38, subjects: 6, completeSubjects: 4, complete: false },
  ],
};

type Extra = Parameters<typeof routeFetch>[0];
function stub(periods: () => AssessmentPeriod[], extra: Extra = []) {
  return routeFetch([
    ["GET", "/api/v1/me", () => json(200, DIRECTOR)],
    ["GET", "/api/v1/auth/csrf", () => json(200, { token: "t" })],
    ["GET", "/api/v1/academic-years", () => json(200, YEARS)],
    ["GET", "/api/v1/academic-years/3/assessment-periods", () => json(200, periods())],
    ["GET", "/api/v1/academic-years/3/semesters", () => json(200, [{ id: "5", number: 1, startDate: "2026-11-01", endDate: "2027-03-31" }])],
    ["GET", "/api/v1/grades", () => json(200, GRADES)],
    ["GET", "/api/v1/tracks", () => json(200, [])],
    ["GET", "/api/v1/schools/9/scores/overview", () => json(200, OVERVIEW)],
    ...extra,
  ]);
}
const posts = (fetch: ReturnType<typeof stub>, path: string) => fetch.mock.calls
  .filter(([u, i]) => String(u) === path && (i as RequestInit).method === "POST")
  .map(([, i]) => JSON.parse(String((i as RequestInit).body)));

describe("SchoolScoresView", () => {
  beforeEach(() => {
    search = new URLSearchParams();
    replace.mockReset();
  });

  it("opens the first test not locked and shows each class with its complete subjects", async () => {
    stub(() => [period("8", 2, false, "Semester 1 exam"), period("6", 0, true, "November test"), period("7", 1, false, "December test")]);
    renderWithProviders(<SchoolScoresView />);
    const list = await screen.findByRole("list", { name: "Classes" });
    expect(screen.getByTestId("classes-done")).toHaveTextContent("1 of 2 classes complete");
    const cards = within(list).getAllByRole("listitem");
    expect(within(cards[0]).getByText("Complete")).toBeInTheDocument();
    expect(within(cards[0]).getByText("6 / 6 subjects")).toBeInTheDocument();
    expect(within(cards[0]).getByText(/40 students/)).toBeInTheDocument();
    expect(within(cards[1]).getByText("Not complete")).toBeInTheDocument();
    expect(within(cards[1]).getByRole("link", { name: "Subjects" })).toHaveAttribute("href", "/scores/classes/51?period=7");
    expect(within(cards[1]).getByRole("link", { name: "Ranking" }))
      .toHaveAttribute("href", "/scores/classes/51/ranking?type=PERIOD&period=7");
    expect(screen.getByTestId("lock-state")).toHaveTextContent("Open for entry");
    // results come from locked scores only
    expect(screen.getByRole("button", { name: "Calculate" })).toBeDisabled();
    expect(screen.getByText(/Lock the test first/)).toBeInTheDocument();
  });

  it("locks the test after a confirmation", async () => {
    let locked = false;
    const fetch = stub(() => [period("7", 1, locked, "December test")], [
      ["POST", "/api/v1/schools/9/assessment-periods/7/lock", () => {
        locked = true;
        return json(200, { periodId: "7", schoolId: "9", locked: true, lockedAt: null, lockedBy: null });
      }],
    ]);
    const user = userEvent.setup();
    renderWithProviders(<SchoolScoresView />);
    await user.click(await screen.findByRole("button", { name: "Lock test" }));
    const dialog = await screen.findByRole("alertdialog");
    expect(dialog).toHaveTextContent("Teachers can no longer enter or change its scores");
    await user.click(within(dialog).getByRole("button", { name: "Lock test" }));
    expect(await screen.findByText("Test locked.")).toBeInTheDocument();
    expect(posts(fetch, "/api/v1/schools/9/assessment-periods/7/lock")).toEqual([{}]);
    await waitFor(() => expect(screen.getByTestId("lock-state")).toHaveTextContent("Locked"));
    expect(screen.getByRole("button", { name: "Calculate" })).toBeEnabled();
  });

  it("keeps showing the test just locked, not the next open one", async () => {
    let locked = false;
    const periods = () => [period("7", 1, locked, "December test"), period("8", 2, false, "Semester 1 exam")];
    stub(periods, [
      ["POST", "/api/v1/schools/9/assessment-periods/7/lock", () => {
        locked = true;
        return json(200, { periodId: "7", schoolId: "9", locked: true, lockedAt: null, lockedBy: null });
      }],
    ]);
    // without ?period the default test is written into the URL …
    const first = renderWithProviders(<SchoolScoresView />);
    await screen.findByRole("button", { name: "Lock test" });
    await waitFor(() => expect(replace).toHaveBeenCalledWith("/scores?period=7"));
    first.unmount();

    // … so once it is locked (and is no longer the default) the screen stays on it
    search = new URLSearchParams("period=7");
    const user = userEvent.setup();
    renderWithProviders(<SchoolScoresView />);
    await user.click(await screen.findByRole("button", { name: "Lock test" }));
    await user.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Lock test" }));
    await waitFor(() => expect(screen.getByTestId("lock-state")).toHaveTextContent("Locked"));
    expect(screen.getByRole("combobox", { name: "Test" })).toHaveTextContent("December test");
  });

  it("asks for a reason to unlock", async () => {
    const fetch = stub(() => [period("7", 1, true, "December test")], [
      ["POST", "/api/v1/schools/9/assessment-periods/7/unlock",
        () => json(200, { periodId: "7", schoolId: "9", locked: false, lockedAt: null, lockedBy: null })],
    ]);
    const user = userEvent.setup();
    renderWithProviders(<SchoolScoresView />);
    await user.click(await screen.findByRole("button", { name: "Unlock" }));
    const dialog = await screen.findByRole("dialog");
    await user.click(within(dialog).getByRole("button", { name: "Unlock" }));
    expect(within(dialog).getByText("Please fill this in.")).toBeInTheDocument();
    expect(posts(fetch, "/api/v1/schools/9/assessment-periods/7/unlock")).toEqual([]);
    await user.type(within(dialog).getByLabelText("Reason"), "  Wrong score for Dara ");
    await user.click(within(dialog).getByRole("button", { name: "Unlock" }));
    expect(await screen.findByText("Test unlocked.")).toBeInTheDocument();
    expect(posts(fetch, "/api/v1/schools/9/assessment-periods/7/unlock")).toEqual([{ reason: "Wrong score for Dara" }]);
  });

  it("shows the server's reason problem on the field", async () => {
    stub(() => [period("7", 1, true, "December test")], [
      ["POST", "/api/v1/schools/9/assessment-periods/7/unlock", () => json(422, {
        code: "VALIDATION_FAILED", detail: "Check the fields.",
        errors: [{ field: "reason", code: "MAX_LENGTH", message: "Reason is too long." }],
      })],
    ]);
    const user = userEvent.setup();
    renderWithProviders(<SchoolScoresView />);
    await user.click(await screen.findByRole("button", { name: "Unlock" }));
    const dialog = await screen.findByRole("dialog");
    await user.type(within(dialog).getByLabelText("Reason"), "x");
    await user.click(within(dialog).getByRole("button", { name: "Unlock" }));
    expect(await within(dialog).findByText("Reason is too long.")).toBeInTheDocument();
  });

  it("calculates the test's results as a job and shows the summary with incomplete classes", async () => {
    const fetch = stub(() => [period("7", 1, true, "December test")], [
      ["POST", "/api/v1/schools/9/results/calculate", () => json(202, { jobId: "j1" })],
      ["GET", "/api/v1/jobs/j1", () => json(200, {
        id: "j1", type: "RESULT_CALCULATION", status: "SUCCEEDED", progress: 100, progressMessage: null,
        result: { classes: 2, calculated: 1, students: 40, incomplete: ["7B: Mathematics, Khmer"], unlocked: ["7C: December test"] },
        resultFileId: null, error: null, createdAt: "2026-12-08T03:00:00Z", finishedAt: "2026-12-08T03:00:02Z",
      })],
    ]);
    const user = userEvent.setup();
    renderWithProviders(<SchoolScoresView />);
    await user.click(await screen.findByRole("button", { name: "Calculate" }));
    const summary = await screen.findByTestId("calc-summary");
    expect(summary).toHaveTextContent("Results calculated for 1 of 2 classes (40 students).");
    expect(summary).toHaveTextContent("7B: Mathematics, Khmer");
    // re-review N-04: a class skipped because its test was unlocked meanwhile is named, with the reason
    expect(summary).toHaveTextContent("Not calculated (the test was unlocked again");
    expect(summary).toHaveTextContent("7C: December test");
    expect(posts(fetch, "/api/v1/schools/9/results/calculate")).toEqual([{ resultType: "PERIOD", assessmentPeriodId: "7" }]);
  });

  it("calculates the whole year and shows a failed job's message", async () => {
    search = new URLSearchParams("type=YEAR&period=7");
    const fetch = stub(() => [period("7", 1, false, "December test")], [
      ["POST", "/api/v1/schools/9/results/calculate", () => json(202, { jobId: "j2" })],
      ["GET", "/api/v1/jobs/j2", () => json(200, {
        id: "j2", type: "RESULT_CALCULATION", status: "FAILED", progress: 10, progressMessage: null, result: null,
        resultFileId: null, error: { code: "INTERNAL_ERROR", message: "Something went wrong." },
        createdAt: "2026-12-08T03:00:00Z", finishedAt: "2026-12-08T03:00:02Z",
      })],
    ]);
    const user = userEvent.setup();
    renderWithProviders(<SchoolScoresView />);
    const card = (await screen.findAllByRole("link", { name: "Ranking" }))[0];
    expect(card).toHaveAttribute("href", "/scores/classes/50/ranking?type=YEAR&year=3");
    // a year is checked by the server (every test of the year must be locked)
    await user.click(screen.getByRole("button", { name: "Calculate" }));
    expect(await screen.findByText("Something went wrong.")).toBeInTheDocument();
    expect(posts(fetch, "/api/v1/schools/9/results/calculate")).toEqual([{ resultType: "YEAR", academicYearId: "3" }]);
  });

  it("refuses with the server's message when a test of the semester is not locked", async () => {
    search = new URLSearchParams("type=SEMESTER");
    stub(() => [period("7", 1, true, "December test")], [
      ["POST", "/api/v1/schools/9/results/calculate",
        () => json(409, { code: "PERIOD_NOT_LOCKED", detail: "Lock November test first." })],
    ]);
    const user = userEvent.setup();
    renderWithProviders(<SchoolScoresView />);
    expect((await screen.findAllByRole("link", { name: "Ranking" }))[0])
      .toHaveAttribute("href", "/scores/classes/50/ranking?type=SEMESTER&semester=5");
    await user.click(screen.getByRole("button", { name: "Calculate" }));
    expect(await screen.findByText("Lock November test first.")).toBeInTheDocument();
  });

  // S5-T09: calculating published results again needs the director's confirmation
  it("asks before calculating published results again", async () => {
    let calls = 0;
    const fetch = stub(() => [period("7", 1, true, "December test")], [
      ["POST", "/api/v1/schools/9/results/calculate", () => (++calls === 1
        ? json(409, { code: "RESULTS_ALREADY_PUBLISHED", detail: "Results are already published." })
        : json(202, { jobId: "j3" }))],
      ["GET", "/api/v1/jobs/j3", () => json(200, {
        id: "j3", type: "RESULT_CALCULATION", status: "SUCCEEDED", progress: 100, progressMessage: null,
        result: { classes: 2, calculated: 2, students: 78, incomplete: [] },
        resultFileId: null, error: null, createdAt: "2026-12-08T03:00:00Z", finishedAt: "2026-12-08T03:00:02Z",
      })],
    ]);
    const user = userEvent.setup();
    renderWithProviders(<SchoolScoresView />);
    await user.click(await screen.findByRole("button", { name: "Calculate" }));
    const dialog = await screen.findByRole("alertdialog", { name: "These results are already published" });
    await user.click(within(dialog).getByRole("button", { name: "Calculate again" }));
    expect(await screen.findByTestId("calc-summary")).toHaveTextContent("Results calculated for 2 of 2 classes");
    expect(posts(fetch, "/api/v1/schools/9/results/calculate")).toEqual([
      { resultType: "PERIOD", assessmentPeriodId: "7" },
      { resultType: "PERIOD", assessmentPeriodId: "7", confirmRepublish: true },
    ]);
  });

  it("publishes every class and lists the ones that could not be published", async () => {
    const fetch = stub(() => [period("7", 1, true, "December test")], [
      ["POST", "/api/v1/classes/50/results/publish", () => json(200, {
        classId: "50", resultType: "PERIOD", periodId: "7", semesterId: null, publishedAt: "2026-12-09T03:00:00Z",
        publishCount: 1, students: 40,
      })],
      ["POST", "/api/v1/classes/51/results/publish",
        () => json(409, { code: "RESULTS_NOT_CALCULATED", detail: "Please calculate results before publishing." })],
    ]);
    const user = userEvent.setup();
    renderWithProviders(<SchoolScoresView />);
    await user.click(await screen.findByRole("button", { name: "Publish" }));
    const dialog = await screen.findByRole("alertdialog", { name: "Publish the results of every class?" });
    await user.click(within(dialog).getByRole("button", { name: "Publish" }));
    const summary = await screen.findByTestId("publish-summary");
    expect(summary).toHaveTextContent("Published: 1 of 2 classes.");
    expect(summary).toHaveTextContent("7B: Please calculate results before publishing.");
    expect(posts(fetch, "/api/v1/classes/50/results/publish")).toEqual([{ resultType: "PERIOD", assessmentPeriodId: "7" }]);
  });

  it("uses Khmer digits on Khmer screens", async () => {
    stub(() => [period("7", 1, false, "December test")]);
    renderWithProviders(<SchoolScoresView />, "km");
    expect(await screen.findByText("៦ / ៦ មុខវិជ្ជា")).toBeInTheDocument();
    expect(screen.getByTestId("classes-done")).toHaveTextContent("ថ្នាក់រួចរាល់ ១ ក្នុងចំណោម ២");
  });

  it("says when the year has no tests", async () => {
    stub(() => []);
    renderWithProviders(<SchoolScoresView />);
    expect(await screen.findByText("No tests have been set for this school year yet.")).toBeInTheDocument();
  });

  it("picks the first open test, or the last one when all are locked", () => {
    expect(defaultPeriod([period("2", 2, false, "b"), period("1", 1, true, "a")])?.id).toBe("2");
    expect(defaultPeriod([period("2", 2, true, "b"), period("1", 1, true, "a")])?.id).toBe("2");
    expect(defaultPeriod([])).toBeUndefined();
  });
});
