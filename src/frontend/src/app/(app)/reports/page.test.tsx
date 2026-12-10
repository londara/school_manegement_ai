// req: FR-RPT-001..005, API-RPT-01..05, API-RPT-07 (S7-T11) — each role starts at its own area, opens the areas
//      below it and comes back; enrollment and dropout reports of the area shown; export (S7-T08)
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { startStep } from "@/components/reports/area-reports";
import { areaDashboard, SCHOOL_DASHBOARD, schoolReport } from "@/components/reports/test-data";
import type { Me } from "@/lib/types";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { meWith, page, queriesOf } from "../fixtures";
import ReportsPage from "./page";

const role = (code: string, scopeType: string, scopeId: string | null): Me["roles"][number] =>
  ({ code, nameKh: code, nameEn: code, scopeType, scopeId });
const MINISTRY = meWith(["REPORT_VIEW_NATIONAL", "REPORT_VIEW_PROVINCE", "REPORT_VIEW_DISTRICT", "REPORT_VIEW_SCHOOL"],
  [role("MINISTRY_OFFICER", "NATIONAL", null)]);
const DISTRICT = meWith(["REPORT_VIEW_DISTRICT", "REPORT_VIEW_SCHOOL"], [role("DISTRICT_OFFICER", "DISTRICT", "1203")]);

describe("startStep", () => {
  it("starts each user at the widest area their roles and permissions allow", () => {
    expect(startStep(MINISTRY)).toEqual({ level: "NATIONAL", id: null });
    expect(startStep(meWith(["REPORT_VIEW_PROVINCE", "REPORT_VIEW_DISTRICT"], [role("PROVINCE_OFFICER", "PROVINCE", "12")])))
      .toEqual({ level: "PROVINCE", id: "12" });
    expect(startStep(DISTRICT)).toEqual({ level: "DISTRICT", id: "1203" });
    expect(startStep(meWith(["REPORT_VIEW_SCHOOL"]))).toEqual({ level: "SCHOOL", id: "1" });
    // a permission without the role's area, or the area without the permission, gives nothing
    expect(startStep(meWith(["REPORT_VIEW_NATIONAL"]))).toBeNull();
    expect(startStep(meWith([]))).toBeNull();
  });
});

describe("Reports page", () => {
  it("opens a province, then a district, and goes back up with the button", async () => {
    routeFetch([
      ["GET", "/api/v1/me", () => json(200, MINISTRY)],
      ["GET", "/api/v1/national/dashboard", () => json(200, areaDashboard("NATIONAL", null, [["12", "Phnom Penh"], ["17", "Siem Reap"]]))],
      ["GET", "/api/v1/provinces/12/dashboard", () => json(200, areaDashboard("PROVINCE", "12", [["1203", "Chamkar Mon"]]))],
      ["GET", "/api/v1/districts/1203/dashboard", () => json(200, areaDashboard("DISTRICT", "1203", [["1", "Hun Sen Wat Phnom"]]))],
    ]);
    renderWithProviders(<ReportsPage />);
    const ui = userEvent.setup();
    expect(await screen.findByRole("heading", { name: "Whole country" })).toBeInTheDocument();
    expect(await screen.findByText(/^Data as of /)).toBeInTheDocument();
    expect(screen.getByRole("columnheader", { name: "Province" })).toBeInTheDocument();
    await ui.click(screen.getByRole("button", { name: "Phnom Penh" }));
    expect(await screen.findByRole("heading", { name: "Phnom Penh" })).toBeInTheDocument();
    expect(await screen.findByRole("columnheader", { name: "District" })).toBeInTheDocument();
    await ui.click(screen.getByRole("button", { name: "Chamkar Mon" }));
    expect(await screen.findByRole("columnheader", { name: "School" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Hun Sen Wat Phnom" })).toBeInTheDocument();
    await ui.click(screen.getByRole("button", { name: "Back to Phnom Penh" }));
    expect(await screen.findByRole("heading", { name: "Phnom Penh" })).toBeInTheDocument();
    await ui.click(screen.getByRole("button", { name: "Back to Whole country" }));
    expect(await screen.findByRole("heading", { name: "Whole country" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /^Back to/ })).not.toBeInTheDocument();
  });

  it("lists the schools of the district in the enrollment and dropout reports, with Excel and PDF export", async () => {
    const fetch = routeFetch([
      ["GET", "/api/v1/me", () => json(200, DISTRICT)],
      ["GET", "/api/v1/districts/1203/dashboard", () => json(200, areaDashboard("DISTRICT", "1203", []))],
      ["GET", "/api/v1/reports/enrollment", () => json(200, page([schoolReport("1", "Wat Phnom"), schoolReport("2", "Toul Kork")]))],
      ["GET", "/api/v1/reports/dropouts", () => json(200, page([schoolReport("1", "Wat Phnom")]))],
    ]);
    renderWithProviders(<ReportsPage />);
    const ui = userEvent.setup();
    expect(await screen.findByText("Nothing to show.")).toBeInTheDocument();
    await ui.click(screen.getByRole("tab", { name: "Enrollment report" }));
    expect(await screen.findByText("Toul Kork")).toBeInTheDocument();
    expect(screen.getByText(/Plain layout for now/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Export to Excel" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Export to PDF" })).toBeInTheDocument();
    const school = screen.getByText("Wat Phnom").closest("details")!;
    expect(within(school).getByText("Students 150")).toBeInTheDocument();
    expect(within(school).getByRole("row", { name: /^Total/ })).toBeInTheDocument();
    expect(queriesOf(fetch, "/api/v1/reports/enrollment")[0].toString()).toBe("scope=DISTRICT&id=1203&limit=25");
    await ui.click(screen.getByRole("tab", { name: "Dropout report" }));
    expect(await screen.findByText("Dropouts 3")).toBeInTheDocument();
  });

  it("shows a school user their school's dashboard", async () => {
    routeFetch([
      ["GET", "/api/v1/me", () => json(200, meWith(["REPORT_VIEW_SCHOOL"]))],
      ["GET", "/api/v1/schools/1/dashboard", () => json(200, SCHOOL_DASHBOARD)],
    ]);
    renderWithProviders(<ReportsPage />);
    expect(await screen.findByText("93.5%")).toBeInTheDocument();
    expect(screen.getByRole("heading", { name: "School" })).toBeInTheDocument();
  });

  it("says so when the user's roles have no area to report on", async () => {
    const fetch = routeFetch([["GET", "/api/v1/me", () => json(200, meWith(["REPORT_VIEW_NATIONAL"]))]]);
    renderWithProviders(<ReportsPage />);
    expect(await screen.findByText("Your role has no area to report on.")).toBeInTheDocument();
    await waitFor(() => expect(fetch).toHaveBeenCalledTimes(1));
  });
});
