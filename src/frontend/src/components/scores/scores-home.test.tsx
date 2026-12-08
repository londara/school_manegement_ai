// req: S4-T06/T07 — directors (SCORE_APPROVE) get the school view, teachers their classes.
import { screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { meWith } from "@/app/(app)/fixtures";
import { ScoresHome } from "./scores-home";

vi.mock("./school-scores", () => ({ SchoolScoresView: () => <p>school view</p> }));
vi.mock("./score-classes", () => ({ ScoreClasses: () => <p>teacher classes</p> }));

describe("ScoresHome", () => {
  it("shows the school view to a director", async () => {
    routeFetch([["GET", "/api/v1/me", () => json(200, meWith(["SCORE_APPROVE"]))]]);
    renderWithProviders(<ScoresHome />);
    expect(await screen.findByText("school view")).toBeInTheDocument();
  });

  it("shows a teacher their classes", async () => {
    routeFetch([["GET", "/api/v1/me", () => json(200, meWith(["SCORE_ENTER"]))]]);
    renderWithProviders(<ScoresHome />);
    expect(await screen.findByText("teacher classes")).toBeInTheDocument();
  });
});
