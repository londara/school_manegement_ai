// req: FR-RPT-001, API-RPT-01 (S7-T11) — today's figures, "data as of", the counts with female and by grade
import { screen, within } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { SchoolDashboard } from "./school-dashboard";
import { SCHOOL_DASHBOARD, totals } from "./test-data";

const PATH = "/api/v1/schools/1/dashboard";

describe("SchoolDashboard", () => {
  it("shows today's attendance and score entry, then the nightly counts with when they were counted", async () => {
    routeFetch([["GET", PATH, () => json(200, SCHOOL_DASHBOARD)]]);
    renderWithProviders(<SchoolDashboard schoolId="1" />);
    expect(await screen.findByText("93.5%")).toBeInTheDocument();
    expect(screen.getByText("8B")).toBeInTheDocument();
    expect(screen.getByText("Score entry: December")).toBeInTheDocument();
    expect(screen.getByText("5 of 8 classes complete")).toBeInTheDocument();
    expect(screen.getByText(/^Live, updated /)).toBeInTheDocument();
    expect(screen.getByText(/^Data as of \d\d\/\d\d\/2026 \d\d:\d\d$/)).toBeInTheDocument();
    expect(screen.getAllByText("320").length).toBeGreaterThan(0);
    expect(screen.getAllByText("160 female").length).toBeGreaterThan(0);
    // the table view of the counts: one row per grade and a total row
    const table = screen.getByRole("table");
    expect(within(table).getAllByRole("row")).toHaveLength(4);
    expect(within(table).getByRole("row", { name: /^Total/ })).toHaveTextContent("320 / F 160");
  });

  it("says when today is no school day and when nothing was counted yet", async () => {
    routeFetch([["GET", PATH, () => json(200, {
      ...SCHOOL_DASHBOARD, dataAsOf: null, grades: [], totals: totals(0), scores: null,
      today: { ...SCHOOL_DASHBOARD.today, schoolDay: false },
    })]]);
    renderWithProviders(<SchoolDashboard schoolId="1" />);
    expect(await screen.findByText("Today is not a school day.")).toBeInTheDocument();
    expect(screen.getByText("Not counted yet. The count runs every night at 01:00.")).toBeInTheDocument();
    expect(screen.queryByRole("table")).not.toBeInTheDocument();
  });

  it("says when every class has taken attendance, and shows a locked score period", async () => {
    routeFetch([["GET", PATH, () => json(200, {
      ...SCHOOL_DASHBOARD, today: { ...SCHOOL_DASHBOARD.today, classesMissing: [] },
      scores: { ...SCHOOL_DASHBOARD.scores, locked: true },
    })]]);
    renderWithProviders(<SchoolDashboard schoolId="1" />);
    expect(await screen.findByText("Every class has taken attendance.")).toBeInTheDocument();
    expect(screen.getByText("Locked")).toBeInTheDocument();
  });

  it("uses Khmer digits and the Khmer period name in Khmer", async () => {
    routeFetch([["GET", PATH, () => json(200, SCHOOL_DASHBOARD)]]);
    renderWithProviders(<SchoolDashboard schoolId="1" />, "km");
    expect((await screen.findAllByText("៣២០")).length).toBeGreaterThan(0);
    expect(screen.getByText(/ខែធ្នូ/)).toBeInTheDocument();
  });

  it("shows the server's error", async () => {
    routeFetch([["GET", PATH, () => json(403, { code: "FORBIDDEN", detail: "Not your school" })]]);
    renderWithProviders(<SchoolDashboard schoolId="1" />);
    expect(await screen.findByText("Not your school")).toBeInTheDocument();
  });
});
