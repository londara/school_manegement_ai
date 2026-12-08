// req: S4-T06 — the class page passes the class from the URL and ?period=.
import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import ScoreClassPage from "./page";

let search = new URLSearchParams("period=7");
vi.mock("next/navigation", () => ({ useParams: () => ({ id: "50" }), useSearchParams: () => search }));
vi.mock("@/components/scores/score-class", () => ({
  ScoreClassView: ({ classId, periodId }: { classId: string; periodId?: string }) => <p>class {classId} {periodId ?? "none"}</p>,
}));

describe("Score class page", () => {
  it("shows the class and test from the URL", () => {
    render(<ScoreClassPage />);
    expect(screen.getByText("class 50 7")).toBeInTheDocument();
  });

  it("asks for the test when the URL has none", () => {
    search = new URLSearchParams();
    render(<ScoreClassPage />);
    expect(screen.getByText("class 50 none")).toBeInTheDocument();
  });
});
