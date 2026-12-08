// req: S4-T07, FR-RES-003, NFR-USE-05 — ranking list: rank / class size with ties, totals to 2 decimals, mention,
// not-calculated state, Khmer digits, printable.
import { screen, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { RankingList, RankRow } from "@/lib/types";
import { RankingView } from "./ranking";

vi.mock("next/navigation", () => ({ useSearchParams: () => new URLSearchParams("school=9") }));

const row = (rank: number, id: string, name: string, average: number, mentionEn: string | null, passing: boolean | null): RankRow => ({
  rank, classSize: 4, enrollmentId: id, studentId: `s${id}`, studentCode: `C${id}`, nameKh: name, nameLatin: `Latin ${id}`,
  gender: "F", total: average * 6, average, percent: average * 2, mentionKh: mentionEn ? `និទ្ទេស ${id}` : null,
  mentionEn, letterGrade: mentionEn ? "B" : null, passing,
});
const LIST: RankingList = {
  classId: "50", className: "7A", resultType: "PERIOD", periodId: "7", semesterId: null,
  calculatedAt: "2026-12-08T03:00:00Z",
  rows: [row(1, "1", "សុខ", 45.5, "Very good", true), row(2, "2", "ចាន់", 30, "Good", true),
    row(2, "3", "កែវ", 30, "Good", true), row(4, "4", "វណ្ណា", 12.25, "Fail", false)],
};
const stub = (list: RankingList) => {
  const fetch = routeFetch([
    ["GET", "/api/v1/classes/50", () => json(404, { code: "NOT_FOUND", detail: "x" })],
    ["GET", "/api/v1/classes/50/results", () => json(200, list)],
  ]);
  return fetch;
};

describe("RankingView", () => {
  it("lists rank / class size with ties, the figures and the mention", async () => {
    const fetch = stub(LIST);
    renderWithProviders(<RankingView classId="50" target={{ type: "PERIOD", periodId: "7" }} />);
    expect(await screen.findByRole("heading", { name: "Ranking · 7A" })).toBeInTheDocument();
    const rows = screen.getAllByRole("row").slice(1);
    expect(rows.map((r) => within(r).getAllByRole("cell")[0].textContent)).toEqual(["1 / 4", "2 / 4", "2 / 4", "4 / 4"]);
    expect(rows[0]).toHaveTextContent("273.00");
    expect(rows[0]).toHaveTextContent("45.50");
    expect(rows[0]).toHaveTextContent("Very good (B)");
    expect(rows[3]).toHaveTextContent("12.25");
    expect(within(rows[3]).getByText(/Fail/)).toHaveClass("text-destructive");
    expect(screen.getByText(/Calculated 08\/12\/2026/)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Scores of the school" })).toHaveAttribute("href", "/scores?school=9");
    expect(screen.getByRole("button", { name: "Print" })).toBeEnabled();
    const call = fetch.mock.calls.find(([u]) => String(u).startsWith("/api/v1/classes/50/results"));
    expect(String(call?.[0])).toBe("/api/v1/classes/50/results?resultType=PERIOD&assessmentPeriodId=7");
  });

  it("says when nothing is calculated yet", async () => {
    stub({ ...LIST, calculatedAt: null, rows: [] });
    renderWithProviders(<RankingView classId="50" target={{ type: "YEAR" }} />);
    expect(await screen.findByText("Results have not been calculated yet.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Print" })).toBeDisabled();
  });

  it("uses Khmer digits and Khmer mentions on Khmer screens", async () => {
    stub(LIST);
    renderWithProviders(<RankingView classId="50" target={{ type: "SEMESTER", semesterId: "5" }} />, "km");
    expect(await screen.findAllByText("២ / ៤")).toHaveLength(2);
    expect(screen.getByText("៤៥.៥០")).toBeInTheDocument();
    expect(screen.getByText(/និទ្ទេស 1/)).toBeInTheDocument();
  });

  it("shows the server's message when the list cannot be read", async () => {
    routeFetch([
      ["GET", "/api/v1/classes/50", () => json(404, { code: "NOT_FOUND", detail: "x" })],
      ["GET", "/api/v1/classes/50/results", () => json(403, { code: "FORBIDDEN", detail: "Not allowed." })],
    ]);
    renderWithProviders(<RankingView classId="50" target={{ type: "PERIOD", periodId: "7" }} />);
    expect(await screen.findByText("Not allowed.")).toBeInTheDocument();
  });
});
