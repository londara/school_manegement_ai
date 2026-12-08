// req: S4-T06 — the sheet page passes the class, ?period= and ?subject= from the URL.
import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import ScoreSheetPage from "./page";

vi.mock("next/navigation", () => ({
  useParams: () => ({ id: "50" }),
  useSearchParams: () => new URLSearchParams("period=7&subject=3"),
}));
vi.mock("@/components/scores/score-sheet", () => ({
  ScoreSheetView: (p: { classId: string; periodId: string; subjectId: string }) =>
    <p>sheet {p.classId} {p.periodId} {p.subjectId}</p>,
}));

describe("Score sheet page", () => {
  it("shows the sheet of the class, test and subject in the URL", () => {
    render(<ScoreSheetPage />);
    expect(screen.getByText("sheet 50 7 3")).toBeInTheDocument();
  });
});
