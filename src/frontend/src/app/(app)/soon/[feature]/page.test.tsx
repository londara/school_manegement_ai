// req: FR-AUTH-008 — menu items for later sprints open this placeholder instead of a 404.
import { screen } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { meWith } from "../../fixtures";
import SoonPage from "./page";

let feature = "attendance";
vi.mock("next/navigation", () => ({ useParams: () => ({ feature }) }));

describe("Coming-soon page", () => {
  beforeEach(() => {
    feature = "attendance";
  });

  it("names the menu item and the sprint it arrives in", async () => {
    routeFetch([["GET", "/api/v1/me", () => json(200, meWith(["ATTENDANCE_VIEW"]))]]);
    renderWithProviders(<SoonPage />);
    expect(await screen.findByText("Attendance")).toBeInTheDocument();
    expect(screen.getByText("This screen is coming")).toBeInTheDocument();
    expect(screen.getByText("It is planned for Sprint 3. The menu already shows where it will be.")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back" })).toHaveAttribute("href", "/");
  });

  it("shows only the general text for a feature not in the user's menu", async () => {
    feature = "reports";
    routeFetch([["GET", "/api/v1/me", () => json(200, meWith([]))]]);
    renderWithProviders(<SoonPage />);
    expect(screen.getByText("This screen is coming")).toBeInTheDocument();
    await screen.findByRole("link", { name: "Back" });
    expect(screen.queryByText("Reports")).not.toBeInTheDocument();
    expect(screen.queryByText(/planned for Sprint/)).not.toBeInTheDocument();
  });

  it("shows the sprint with Khmer digits in Khmer", async () => {
    feature = "scores";
    routeFetch([["GET", "/api/v1/me", () => json(200, meWith(["SCORE_ENTER"]))]]);
    renderWithProviders(<SoonPage />, "km");
    expect(await screen.findByText(/ដំណាក់កាល ៤/)).toBeInTheDocument();
  });
});
