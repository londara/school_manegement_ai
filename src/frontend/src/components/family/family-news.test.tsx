// req: S6-T10, FR-COM-003 (school news on the family home), RA-5-05 (school-year switch for report books), NFR-USE-05
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { json, renderWithProviders } from "@/test/render";
import type { AcademicYear, AnnouncementBrief, FamilyChild, FamilySummary, ResultSummary } from "@/lib/types";
import { ChildHome } from "./child-home";

vi.mock("next/navigation", () => ({ useRouter: () => ({ replace: vi.fn(), push: vi.fn() }) }));

const CHILD: FamilyChild = {
  studentId: "1", studentCode: "C1", nameKh: "សុខា", nameLatin: "Sokha", gender: "F",
  placement: { enrollmentId: "e1", classId: "c1", className: "8A", gradeId: 8, schoolId: "9", schoolNameKh: "សាលា ក",
    schoolNameEn: "School A", academicYearId: "3", status: "ACTIVE" },
};
const NEWS: AnnouncementBrief[] = [
  { id: "41", title: "Parents meeting", body: "Friday at 8:00", createdAt: "2026-12-08T03:00:00Z" },
  { id: "40", title: "Holiday", body: "No school on Monday", createdAt: "2026-12-01T03:00:00Z" },
];
const YEARS: AcademicYear[] = [
  { id: "2", name: "2025-2026", startDate: "2025-11-01", endDate: "2026-08-31", current: false },
  { id: "3", name: "2026-2027", startDate: "2026-11-01", endDate: "2027-08-31", current: true },
  { id: "4", name: "2099-2100", startDate: "2099-11-01", endDate: "2100-08-31", current: false },
];
const result = (id: string, name: string, className: string): ResultSummary => ({
  resultId: id, resultType: "PERIOD", periodId: id, semesterId: null, nameKh: name, nameEn: name, semester: 1,
  classId: className, className, average: 14, percent: 70, rank: 2, classSize: 40, mentionKh: null, mentionEn: null,
  passing: true, publishedAt: null,
});

function stub(news: AnnouncementBrief[]) {
  const fn = vi.fn(async (input: RequestInfo | URL) => {
    const url = new URL(String(input), "http://x");
    const p = url.pathname;
    if (p === "/api/v1/me/children/1/summary") {
      const s: FamilySummary = {
        child: CHILD, month: "2026-12", absences: { permission: 0, noPermission: 0, late: 0 }, latestResult: null,
        announcements: news,
      };
      return json(200, s);
    }
    if (p === "/api/v1/me/children/1/attendance") return json(200, { month: "2026-12", days: [], totals: { permission: 0, noPermission: 0, late: 0 } });
    if (p === "/api/v1/academic-years") return json(200, { items: YEARS });
    if (p === "/api/v1/me/children/1/results") {
      return json(200, url.searchParams.get("academicYearId") === "2"
        ? [result("21", "June test", "7A")]
        : [result("31", "December test", "8A")]);
    }
    throw new Error(`unexpected fetch ${url}`);
  });
  vi.stubGlobal("fetch", fn);
  return fn;
}

describe("Family home: school news and school year", () => {
  it("shows the school's latest news with a link to all announcements", async () => {
    stub(NEWS);
    renderWithProviders(<ChildHome studentId="1" />);
    const news = await screen.findByTestId("school-news");
    expect(within(news).getByText("School news")).toBeInTheDocument();
    expect(within(news).getByText("Parents meeting")).toBeInTheDocument();
    expect(within(news).getByText("No school on Monday")).toBeInTheDocument();
    expect(within(news).getByText("08/12/2026")).toBeInTheDocument();
    expect(within(news).getByRole("link", { name: "Announcements" })).toHaveAttribute("href", "/announcements");
  });

  it("says when the school has no news, in Khmer", async () => {
    stub([]);
    renderWithProviders(<ChildHome studentId="1" />, "km");
    const news = await screen.findByTestId("school-news");
    expect(within(news).getByText(/មិនទាន់មាន/)).toBeInTheDocument();
    expect(within(news).queryByRole("link")).not.toBeInTheDocument();
  });

  it("opens the report books of an earlier school year; years not started are not offered", async () => {
    const fetch = stub(NEWS);
    renderWithProviders(<ChildHome studentId="1" />);
    expect(await screen.findByText("December test")).toBeInTheDocument();
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("combobox", { name: "School year" }));
    expect(screen.queryByRole("option", { name: "2099-2100" })).not.toBeInTheDocument();
    await ui.click(await screen.findByRole("option", { name: "2025-2026" }));

    expect(await screen.findByText("June test")).toBeInTheDocument();
    expect(screen.queryByText("December test")).not.toBeInTheDocument();
    // the book link carries the chosen year
    expect(screen.getByRole("link", { name: /June test/ }).getAttribute("href")).toContain("year=2");
    await waitFor(() => expect(fetch.mock.calls.some(([u]) => String(u).includes("academicYearId=2"))).toBe(true));
  });

  it("writes the years in Khmer digits", async () => {
    stub(NEWS);
    renderWithProviders(<ChildHome studentId="1" />, "km");
    expect(await screen.findByRole("combobox", { name: "ឆ្នាំសិក្សា" })).toHaveTextContent("២០២៦-២០២៧");
  });
});
