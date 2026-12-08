// req: S3-T08 — the sheet page passes the class from the URL and ?date=.
import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import AttendanceSheetPage from "./page";

let search = new URLSearchParams("date=2026-12-07");
vi.mock("next/navigation", () => ({ useParams: () => ({ id: "50" }), useSearchParams: () => search }));
vi.mock("@/components/attendance/attendance-sheet", () => ({
  AttendanceSheetView: ({ classId, date }: { classId: string; date?: string }) => <p>sheet {classId} {date ?? "today"}</p>,
}));

describe("Attendance sheet page", () => {
  it("shows the class and date from the URL", () => {
    render(<AttendanceSheetPage />);
    expect(screen.getByText("sheet 50 2026-12-07")).toBeInTheDocument();
  });

  it("leaves the date to the sheet when the URL has none", () => {
    search = new URLSearchParams();
    render(<AttendanceSheetPage />);
    expect(screen.getByText("sheet 50 today")).toBeInTheDocument();
  });
});
