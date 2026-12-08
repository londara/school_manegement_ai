// req: S3-T09, FR-ATT-005, API-ATT-03 — director's daily status: counts, taken / not taken, links, filter,
// nationwide users choose a school, Khmer digits.
import { fireEvent, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { DailyStatus, Me } from "@/lib/types";
import { GRADES } from "../classes/fixtures";
import { DailyStatusView } from "./daily-status";

const replace = vi.fn();
let search = new URLSearchParams();
vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace, push: vi.fn() }),
  usePathname: () => "/attendance",
  useSearchParams: () => search,
}));

const DIRECTOR: Me = {
  id: "7", username: "d1", displayName: "Director", phone: null, email: null, preferredLanguage: "en",
  mustChangePassword: false, permissions: ["ATTENDANCE_VIEW", "ATTENDANCE_TAKE", "CLASS_MANAGE"],
  roles: [{ code: "SCHOOL_DIRECTOR", nameKh: "នាយក", nameEn: "Director", scopeType: "SCHOOL", scopeId: "9" }],
};
const DAILY: DailyStatus = {
  schoolId: "9", date: "2026-12-08", schoolDay: true, taken: 1, notTaken: 1, absent: 3, late: 2,
  classes: [
    { classId: "50", className: "7A", gradeId: 7, students: 40, taken: true, takenAt: "2026-12-08T00:15:00Z",
      late: 2, absentPermission: 1, absentNoPermission: 2 },
    { classId: "51", className: "7B", gradeId: 7, students: 38, taken: false, takenAt: null,
      late: 0, absentPermission: 0, absentNoPermission: 0 },
  ],
};

const routes = (me: Me, daily: DailyStatus = DAILY) => routeFetch([
  ["GET", "/api/v1/me", () => json(200, me)],
  ["GET", "/api/v1/grades", () => json(200, GRADES)],
  ["GET", "/api/v1/tracks", () => json(200, [])],
  ["GET", /^\/api\/v1\/schools\/\d+\/attendance\/daily$/, () => json(200, daily)],
  ["GET", "/api/v1/schools", () => json(200, { items: [], page: { limit: 25, nextCursor: null, hasMore: false } })],
]);

describe("DailyStatusView", () => {
  beforeEach(() => {
    replace.mockReset();
    search = new URLSearchParams();
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(new Date("2026-12-08T03:00:00Z"));
  });
  afterEach(() => vi.useRealTimers());

  it("shows the counts and each class with its status and links", async () => {
    const fetch = routes(DIRECTOR);
    renderWithProviders(<DailyStatusView />);
    expect(await screen.findByTestId("stat-taken")).toHaveTextContent("1 / 2");
    expect(screen.getByTestId("stat-not-taken")).toHaveTextContent("1");
    expect(screen.getByTestId("stat-absent")).toHaveTextContent("3");
    expect(screen.getByTestId("stat-late")).toHaveTextContent("2");
    expect(String(fetch.mock.calls.find((c) => String(c[0]).includes("/daily"))?.[0]))
      .toBe("/api/v1/schools/9/attendance/daily?date=2026-12-08");

    const cards = within(screen.getByRole("list", { name: "Daily attendance" })).getAllByRole("listitem");
    expect(within(cards[0]).getByText("Taken at 07:15")).toBeInTheDocument();
    expect(within(cards[0]).getByText("40 students · 2 late · 3 absent")).toBeInTheDocument();
    expect(within(cards[0]).getByRole("link", { name: "Open" })).toHaveAttribute("href", "/attendance/classes/50?date=2026-12-08");
    expect(within(cards[0]).getByRole("link", { name: "Month" })).toHaveAttribute("href", "/attendance/classes/50/summary?month=2026-12");
    expect(within(cards[1]).getByText("Not taken yet")).toBeInTheDocument();
  });

  it("filters to the classes not taken and changes the date in the URL", async () => {
    routes(DIRECTOR);
    const user = userEvent.setup();
    renderWithProviders(<DailyStatusView />);
    await screen.findByTestId("stat-taken");
    await user.click(screen.getByRole("switch", { name: "Only classes not taken" }));
    const cards = within(screen.getByRole("list", { name: "Daily attendance" })).getAllByRole("listitem");
    expect(cards).toHaveLength(1);
    expect(within(cards[0]).getByText("7B")).toBeInTheDocument();

    // jsdom cannot type into date fields: change the value directly
    fireEvent.change(screen.getByLabelText("Date"), { target: { value: "2026-12-07" } });
    expect(replace).toHaveBeenLastCalledWith("/attendance?date=2026-12-07");
  });

  it("says when the day is not a school day and when there are no classes", async () => {
    routes(DIRECTOR, { ...DAILY, schoolDay: false, classes: [], taken: 0, notTaken: 0, absent: 0, late: 0 });
    renderWithProviders(<DailyStatusView />);
    expect(await screen.findByText("This is not a school day.")).toBeInTheDocument();
    expect(screen.getByText("This school has no classes in the school year of this date.")).toBeInTheDocument();
  });

  it("asks nationwide users for a school before loading", async () => {
    const admin: Me = { ...DIRECTOR, roles: [{ code: "SUPER_ADMIN", nameKh: "x", nameEn: "Super admin", scopeType: "SYSTEM", scopeId: null }] };
    const fetch = routes(admin);
    renderWithProviders(<DailyStatusView />);
    expect((await screen.findAllByText("Choose…")).length).toBeGreaterThan(0);
    expect(fetch.mock.calls.some((c) => String(c[0]).includes("/daily"))).toBe(false);
  });

  it("uses Khmer digits on Khmer screens", async () => {
    search = new URLSearchParams("school=9&date=2026-12-08");
    routes(DIRECTOR);
    renderWithProviders(<DailyStatusView />, "km");
    expect(await screen.findByTestId("stat-taken")).toHaveTextContent("១ / ២");
    expect(screen.getByText("បានស្រង់ម៉ោង ០៧:១៥")).toBeInTheDocument();
  });
});
