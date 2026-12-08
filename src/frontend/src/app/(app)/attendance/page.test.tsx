// req: S3-T09 — the attendance page shows the school's daily status.
import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import AttendancePage from "./page";

vi.mock("@/components/attendance/daily-status", () => ({ DailyStatusView: () => <p>daily status</p> }));

describe("Attendance page", () => {
  it("shows the daily status", () => {
    render(<AttendancePage />);
    expect(screen.getByText("daily status")).toBeInTheDocument();
  });
});
