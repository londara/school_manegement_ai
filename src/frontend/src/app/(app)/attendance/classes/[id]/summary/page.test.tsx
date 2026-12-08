// req: S3-T09 — the monthly totals page passes the class from the URL and ?month=.
import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import MonthSummaryPage from "./page";

let search = new URLSearchParams("month=2026-11");
vi.mock("next/navigation", () => ({ useParams: () => ({ id: "50" }), useSearchParams: () => search }));
vi.mock("@/components/attendance/month-summary", () => ({
  MonthSummaryView: ({ classId, month }: { classId: string; month?: string }) => <p>month {classId} {month ?? "now"}</p>,
}));

describe("Monthly attendance page", () => {
  it("shows the class and month from the URL", () => {
    render(<MonthSummaryPage />);
    expect(screen.getByText("month 50 2026-11")).toBeInTheDocument();
  });

  it("leaves the month to the view when the URL has none", () => {
    search = new URLSearchParams();
    render(<MonthSummaryPage />);
    expect(screen.getByText("month 50 now")).toBeInTheDocument();
  });
});
