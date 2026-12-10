// req: FR-AUTH-008 — menu items for later sprints open this placeholder instead of a 404.
import { screen } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { meWith } from "../../fixtures";
import SoonPage from "./page";

let feature = "planning";
vi.mock("next/navigation", () => ({ useParams: () => ({ feature }) }));

// Every screen up to Sprint 7 exists, so a screen of a later sprint is added here for users with REPORT_VIEW_SCHOOL.
vi.mock("@/lib/menu", async (importOriginal) => {
  const menu = await importOriginal<typeof import("@/lib/menu")>();
  return {
    ...menu,
    menuFor: (me: Parameters<typeof menu.menuFor>[0]) => {
      const groups = menu.menuFor(me);
      if (!me.permissions.includes("REPORT_VIEW_SCHOOL")) return groups;
      return [...groups, { key: "later", items: [{ key: "schools", href: "/soon/planning", icon: "school" as const, sprint: 9 }] }];
    },
  };
});

describe("Coming-soon page", () => {
  beforeEach(() => {
    feature = "planning";
  });

  it("names the menu item and the sprint it arrives in", async () => {
    routeFetch([["GET", "/api/v1/me", () => json(200, meWith(["REPORT_VIEW_SCHOOL"]))]]);
    renderWithProviders(<SoonPage />);
    expect(await screen.findByText("Schools")).toBeInTheDocument();
    expect(screen.getByText("This screen is coming")).toBeInTheDocument();
    expect(screen.getByText("It is planned for Sprint 9. The menu already shows where it will be.")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back" })).toHaveAttribute("href", "/");
  });

  it("shows only the general text for a feature not in the user's menu", async () => {
    routeFetch([["GET", "/api/v1/me", () => json(200, meWith([]))]]);
    renderWithProviders(<SoonPage />);
    expect(screen.getByText("This screen is coming")).toBeInTheDocument();
    await screen.findByRole("link", { name: "Back" });
    expect(screen.queryByText("Schools")).not.toBeInTheDocument();
    expect(screen.queryByText(/planned for Sprint/)).not.toBeInTheDocument();
  });

  it("shows the sprint with Khmer digits in Khmer", async () => {
    routeFetch([["GET", "/api/v1/me", () => json(200, meWith(["REPORT_VIEW_SCHOOL"]))]]);
    renderWithProviders(<SoonPage />, "km");
    expect(await screen.findByText(/ដំណាក់កាល ៩/)).toBeInTheDocument();
  });
});
