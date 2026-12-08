// req: S3-T09, FR-ATT-006, API-ATT-05, NFR-USE-05 — monthly totals per student: Khmer digits, missing days, print.
import { fireEvent, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { MonthSummary } from "@/lib/types";
import { CLASS, GRADES } from "../classes/fixtures";
import { MonthSummaryView } from "./month-summary";

const replace = vi.fn();
vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace, push: vi.fn() }),
  usePathname: () => "/attendance/classes/50/summary",
}));

const SUMMARY: MonthSummary = {
  classId: "50", month: "2026-12", schoolDays: 6, daysTaken: 5,
  students: [
    { enrollmentId: "1", studentId: "s1", studentCode: "S001", nameKh: "សុខ ដារា", late: 2, absentPermission: 1, absentNoPermission: 3 },
    { enrollmentId: "2", studentId: "s2", studentCode: "S002", nameKh: "ចាន់ វិបុល", late: 0, absentPermission: 0, absentNoPermission: 0 },
  ],
};
const routes = (summary: () => Response) => routeFetch([
  ["GET", "/api/v1/classes/50", () => json(200, CLASS)],
  ["GET", "/api/v1/grades", () => json(200, GRADES)],
  ["GET", "/api/v1/tracks", () => json(200, [])],
  ["GET", "/api/v1/classes/50/attendance/summary", summary],
]);

describe("MonthSummaryView", () => {
  beforeEach(() => {
    replace.mockReset();
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(new Date("2026-12-08T03:00:00Z"));
  });
  afterEach(() => vi.useRealTimers());

  it("lists each student's totals for this month and prints", async () => {
    const fetch = routes(() => json(200, SUMMARY));
    const print = vi.spyOn(window, "print").mockImplementation(() => {});
    const user = userEvent.setup();
    renderWithProviders(<MonthSummaryView classId="50" />);

    expect(await screen.findByRole("heading", { name: "Monthly attendance · 7A" })).toBeInTheDocument();
    expect(String(fetch.mock.calls.find((c) => String(c[0]).includes("/summary"))?.[0]))
      .toBe("/api/v1/classes/50/attendance/summary?month=2026-12");
    expect(screen.getByTestId("school-days")).toHaveTextContent("6");
    expect(screen.getByTestId("days-taken")).toHaveTextContent("5");
    expect(screen.getByText(/Attendance is missing for 1 school days/)).toBeInTheDocument();
    const row = screen.getByRole("row", { name: /សុខ ដារា/ });
    expect(within(row).getAllByRole("cell").map((c) => c.textContent)).toEqual(["1", "S001", "សុខ ដារា", "2", "1", "3", "4"]);

    await user.click(screen.getByRole("button", { name: "Print" }));
    expect(print).toHaveBeenCalled();
    expect(screen.getByRole("link", { name: "Attendance" })).toHaveAttribute("href", "/attendance/classes/50");
  });

  it("changes the month in the URL", async () => {
    routes(() => json(200, SUMMARY));
    renderWithProviders(<MonthSummaryView classId="50" month="2026-11" />);
    await screen.findByTestId("school-days");
    const input = screen.getByLabelText("Month");
    expect(input).toHaveValue("2026-11");
    fireEvent.change(input, { target: { value: "2026-10" } }); // jsdom cannot type into month fields
    expect(replace).toHaveBeenLastCalledWith("/attendance/classes/50/summary?month=2026-10");
  });

  it("uses Khmer digits on Khmer screens and shows errors", async () => {
    routes(() => json(200, { ...SUMMARY, daysTaken: 6 }));
    const { unmount } = renderWithProviders(<MonthSummaryView classId="50" month="2026-12" />, "km");
    expect(await screen.findByTestId("school-days")).toHaveTextContent("៦");
    const row = screen.getByRole("row", { name: /សុខ ដារា/ });
    expect(within(row).getAllByRole("cell").map((c) => c.textContent)).toEqual(["១", "S001", "សុខ ដារា", "២", "១", "៣", "៤"]);
    expect(screen.queryByText(/ខ្វះវត្តមាន/)).not.toBeInTheDocument();
    unmount();

    routes(() => json(403, { code: "FORBIDDEN", detail: "Not allowed." }));
    renderWithProviders(<MonthSummaryView classId="50" month="bad" />);
    expect(await screen.findAllByText("Not allowed.")).not.toHaveLength(0);
  });
});
