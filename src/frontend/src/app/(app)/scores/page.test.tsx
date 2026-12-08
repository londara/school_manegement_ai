// req: S4-T06 — the scores page shows the director or teacher view.
import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import ScoresPage from "./page";

vi.mock("@/components/scores/scores-home", () => ({ ScoresHome: () => <p>score classes</p> }));

describe("Scores page", () => {
  it("shows the director or teacher view", () => {
    render(<ScoresPage />);
    expect(screen.getByText("score classes")).toBeInTheDocument();
  });
});
