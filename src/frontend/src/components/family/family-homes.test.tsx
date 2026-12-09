// req: S5-T10, FR-PAR-002/003, NFR-USE-03/05 — parent home: child switcher, class, this month's counts, latest
// published result, attendance month by month, report book list; student home; Khmer digits; errors.
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders } from "@/test/render";
import type { AttendanceMonth, FamilyChild, FamilySummary, ResultSummary } from "@/lib/types";
import { shiftMonth } from "./child-home";
import { ParentHome, StudentHomeView } from "./family-homes";

let search = new URLSearchParams();
const replace = vi.fn();
vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace, push: vi.fn() }),
  usePathname: () => "/my-children",
  useSearchParams: () => search,
}));

const child = (id: string, name: string, className: string): FamilyChild => ({
  studentId: id, studentCode: `C${id}`, nameKh: name, nameLatin: `Latin ${id}`, gender: "F",
  placement: { enrollmentId: `e${id}`, classId: `c${id}`, className, gradeId: 7, schoolId: "9", schoolNameKh: "សាលា ក",
    schoolNameEn: "School A", academicYearId: "3", status: "ACTIVE" },
});
const CHILDREN = [child("1", "សុខា", "7A"), child("2", "ដារា", "10B")];
const summary = (c: FamilyChild, published: boolean): FamilySummary => ({
  child: c, month: "2026-12", absences: { permission: 1, noPermission: 2, late: 0 }, announcements: [],
  latestResult: published ? {
    resultId: "r1", resultType: "PERIOD", periodId: "7", semesterId: null, nameKh: "ប្រឡងខែធ្នូ", nameEn: "December test",
    semester: 1, average: 14, percent: 70, rank: 2, classSize: 40, mentionKh: "ល្អ", mentionEn: "Good", passing: true,
    publishedAt: "2026-12-09T03:00:00Z",
  } : null,
});
const month = (m: string, days: AttendanceMonth["days"]): AttendanceMonth => ({
  month: m, days, totals: {
    permission: days.filter((d) => d.status === "ABSENT_PERMISSION").length,
    noPermission: days.filter((d) => d.status === "ABSENT_NO_PERMISSION").length,
    late: days.filter((d) => d.status === "LATE").length,
  },
});
const RESULTS: ResultSummary[] = [
  { resultId: "r1", resultType: "PERIOD", periodId: "7", semesterId: null, nameKh: "ប្រឡងខែធ្នូ", nameEn: "December test",
    semester: 1, classId: "c1", className: "7A", average: 14, percent: 70, rank: 2, classSize: 40, mentionKh: "ល្អ",
    mentionEn: "Good", passing: true, publishedAt: null },
  { resultId: "r5", resultType: "SEMESTER", periodId: null, semesterId: "5", nameKh: null, nameEn: null,
    semester: 1, classId: "c1", className: "7A", average: 15.5, percent: 77.5, rank: 1, classSize: 40, mentionKh: "ល្អ",
    mentionEn: "Good", passing: true, publishedAt: null },
];

function stub(children: FamilyChild[] = CHILDREN, published = true) {
  const fn = vi.fn(async (input: RequestInfo | URL) => {
    const url = new URL(String(input), "http://x");
    const p = url.pathname;
    if (p === "/api/v1/me/children") return json(200, children);
    const m = p.match(/^\/api\/v1\/me\/children\/(\d+)\/(summary|attendance|results)$/);
    if (m) {
      const c = children.find((x) => x.studentId === m[1]);
      if (!c) return json(404, { code: "NOT_FOUND", detail: "Not found." });
      if (m[2] === "summary") return json(200, summary(c, published));
      if (m[2] === "results") return json(200, published ? RESULTS : []);
      const asked = url.searchParams.get("month");
      return json(200, asked === "2026-11"
        ? month("2026-11", [])
        : month("2026-12", [{ date: "2026-12-03", status: "ABSENT_NO_PERMISSION", note: "sick?" },
          { date: "2026-12-07", status: "ABSENT_PERMISSION", note: null }]));
    }
    if (p === "/api/v1/me/student") {
      return json(200, { summary: summary(children[0], published), results: [] });
    }
    throw new Error(`unexpected fetch ${url}`);
  });
  vi.stubGlobal("fetch", fn);
  return fn;
}

describe("ParentHome", () => {
  beforeEach(() => {
    search = new URLSearchParams();
    replace.mockReset();
  });
  afterEach(() => vi.unstubAllGlobals());

  it("shows the first child: class, this month, latest result, attendance and report books", async () => {
    stub();
    renderWithProviders(<ParentHome />);
    expect(await screen.findByTestId("child-class")).toHaveTextContent("Class 7A");
    expect(screen.getByTestId("child-class")).toHaveTextContent("School A");
    const choices = within(screen.getByRole("group", { name: "Choose a child" })).getAllByRole("button");
    expect(choices.map((x) => x.getAttribute("aria-pressed"))).toEqual(["true", "false"]);
    expect(screen.getAllByTestId("count-noPermission")[0]).toHaveTextContent("2");
    const latest = screen.getByTestId("latest-result");
    expect(latest).toHaveTextContent("December test");
    expect(latest).toHaveTextContent("14.00");
    expect(latest).toHaveTextContent("2 of 40");
    expect(within(latest).getByRole("link", { name: "Open the report book" }))
      .toHaveAttribute("href", "/family/1/report-book?year=3&type=PERIOD&period=7");
    // attendance of this month: the days with a record
    const days = await screen.findByRole("list", { name: "Days absent or late" });
    expect(within(days).getAllByRole("listitem").map((li) => li.textContent)).toEqual([
      "03/12/2026Absent without permissionsick?", "07/12/2026Absent with permission"]);
    // the report books of the year
    const books = await screen.findByRole("list", { name: "Report books" });
    const links = within(books).getAllByRole("link");
    expect(links.map((l) => l.getAttribute("href"))).toEqual([
      "/family/1/report-book?year=3&type=PERIOD&period=7", "/family/1/report-book?year=3&type=SEMESTER&semester=5"]);
    expect(links[1]).toHaveTextContent("Semester 1");
    expect(links[1]).toHaveTextContent("Average 15.50 · rank 1 of 40");
  });

  it("switches child with the large buttons", async () => {
    stub();
    renderWithProviders(<ParentHome />);
    await userEvent.click(await screen.findByRole("button", { name: /ដារា/ }));
    expect(replace).toHaveBeenCalledWith("/my-children?child=2");
  });

  it("opens the child named in the address", async () => {
    search = new URLSearchParams("child=2");
    stub();
    renderWithProviders(<ParentHome />);
    expect(await screen.findByTestId("child-class")).toHaveTextContent("Class 10B");
  });

  it("goes month by month", async () => {
    const fetch = stub();
    renderWithProviders(<ParentHome />);
    await screen.findByRole("list", { name: "Days absent or late" });
    expect(screen.getByTestId("month-name")).toHaveTextContent("December 2026");
    await userEvent.click(screen.getByRole("button", { name: "Previous month" }));
    expect(await screen.findByText("Present every school day.")).toBeInTheDocument();
    expect(screen.getByTestId("month-name")).toHaveTextContent("November 2026");
    expect(fetch.mock.calls.some(([u]) => String(u) === "/api/v1/me/children/1/attendance?month=2026-11")).toBe(true);
  });

  it("says when nothing is published yet and when no child is linked", async () => {
    stub([CHILDREN[0]], false);
    const { unmount } = renderWithProviders(<ParentHome />);
    await waitFor(() => expect(screen.getAllByText("No results have been published yet.")).toHaveLength(2));
    expect(screen.queryByRole("group", { name: "Choose a child" })).not.toBeInTheDocument();
    expect(screen.getByRole("heading", { name: "សុខា" })).toBeInTheDocument();
    unmount();
    stub([]);
    renderWithProviders(<ParentHome />);
    expect(await screen.findByText(/No child is linked to your account yet/)).toBeInTheDocument();
  });

  it("uses Khmer words and digits on Khmer screens", async () => {
    stub();
    renderWithProviders(<ParentHome />, "km");
    expect(await screen.findByTestId("latest-result")).toHaveTextContent("២ ក្នុងចំណោម ៤០");
    expect(screen.getByTestId("latest-result")).toHaveTextContent("ប្រឡងខែធ្នូ");
    expect(screen.getAllByTestId("count-noPermission")[0]).toHaveTextContent("២");
    expect(await screen.findByText("អវត្តមានឥតច្បាប់", { selector: "li span" })).toBeInTheDocument();
  });

  it("shows the server's message when the children cannot be read", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => json(403, { code: "FORBIDDEN", detail: "Parents only." })));
    renderWithProviders(<ParentHome />);
    expect(await screen.findByText("Parents only.")).toBeInTheDocument();
  });
});

describe("StudentHomeView", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("shows the student's own class and attendance", async () => {
    stub([CHILDREN[0]]);
    renderWithProviders(<StudentHomeView />);
    expect(await screen.findByRole("heading", { name: "My results" })).toBeInTheDocument();
    expect(await screen.findByTestId("child-class")).toHaveTextContent("Class 7A");
    await waitFor(() => expect(screen.getByTestId("latest-result")).toHaveTextContent("14.00"));
  });
});

describe("shiftMonth", () => {
  it("moves across years", () => {
    expect(shiftMonth("2026-01", -1)).toBe("2025-12");
    expect(shiftMonth("2026-12", 1)).toBe("2027-01");
  });
});
