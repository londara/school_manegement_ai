// req: S3-T08 — "Today" shows the teacher's classes.
import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import TodayPage from "./page";

vi.mock("@/components/attendance/today-classes", () => ({ TodayClasses: () => <p>today classes</p> }));

describe("Today page", () => {
  it("shows the teacher's classes", () => {
    render(<TodayPage />);
    expect(screen.getByText("today classes")).toBeInTheDocument();
  });
});
