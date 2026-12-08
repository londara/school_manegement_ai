// req: S4-T07 — the ranking page passes the class and the result type with its period or semester from the URL.
import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import RankingPage from "./page";

let search = new URLSearchParams("type=SEMESTER&semester=5");
vi.mock("next/navigation", () => ({ useParams: () => ({ id: "50" }), useSearchParams: () => search }));
vi.mock("@/components/scores/ranking", () => ({
  RankingView: ({ classId, target }: { classId: string; target: { type: string; periodId?: string; semesterId?: string } }) =>
    <p>ranking {classId} {target.type} {target.periodId ?? "-"} {target.semesterId ?? "-"}</p>,
}));

describe("Ranking page", () => {
  it("reads the type and semester from the URL", () => {
    render(<RankingPage />);
    expect(screen.getByText("ranking 50 SEMESTER - 5")).toBeInTheDocument();
  });

  it("falls back to a test ranking for an unknown type", () => {
    search = new URLSearchParams("type=WRONG&period=7");
    render(<RankingPage />);
    expect(screen.getByText("ranking 50 PERIOD 7 -")).toBeInTheDocument();
  });
});
