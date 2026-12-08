// req: S2-T11, FR-ADM-005..007 — academic setup: six tabs, read-only for users who cannot change national data.
import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { meWith, SUPER_ADMIN } from "../../fixtures";
import AcademicSetupPage from "./page";

// Each tab has its own tests; here only the page around them matters.
vi.mock("@/components/academic/years-tab", () => ({ YearsTab: () => <p>years tab</p> }));
vi.mock("@/components/academic/calendar-tab", () => ({ CalendarTab: () => <p>calendar tab</p> }));
vi.mock("@/components/academic/school-days-tab", () => ({ SchoolDaysTab: () => <p>school days tab</p> }));
vi.mock("@/components/academic/subjects-tab", () => ({ SubjectsTab: () => <p>subjects tab</p> }));
vi.mock("@/components/academic/curriculum-tab", () => ({ CurriculumTab: () => <p>curriculum tab</p> }));
vi.mock("@/components/academic/mentions-tab", () => ({ MentionsTab: () => <p>mentions tab</p> }));

describe("Academic setup page", () => {
  it("opens on the years tab and switches tabs", async () => {
    routeFetch([["GET", "/api/v1/me", () => json(200, SUPER_ADMIN)]]);
    renderWithProviders(<AcademicSetupPage />);
    expect(screen.getByRole("heading", { level: 1, name: "Academic setup" })).toBeInTheDocument();
    expect(screen.getAllByRole("tab").map((t) => t.textContent))
      .toEqual(["Years", "Calendar", "School days", "Subjects", "Curriculum", "Mention bands"]);
    expect(screen.getByText("years tab")).toBeInTheDocument();
    const ui = userEvent.setup();
    await ui.click(screen.getByRole("tab", { name: "Curriculum" }));
    expect(screen.getByText("curriculum tab")).toBeInTheDocument();
    expect(screen.queryByText("years tab")).not.toBeInTheDocument();
    expect(await screen.findByText("Academic years, calendar, subjects, curriculum and mention bands used by every school."))
      .toBeInTheDocument();
  });

  it("tells school staff the settings are national and read-only", async () => {
    routeFetch([["GET", "/api/v1/me", () => json(200, meWith(["CURRICULUM_MANAGE"]))]]);
    renderWithProviders(<AcademicSetupPage />);
    expect(await screen.findByText("These settings are set nationally. You can view them but not change them."))
      .toBeInTheDocument();
  });
});
