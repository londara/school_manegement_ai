// req: FR-ADM-006, API-CAL-03/04/05 — calendar tab: semesters and assessment periods
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import type { YearCalendar } from "@/lib/types";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { CalendarTab } from "./calendar-tab";
import { ADMIN, SCHOOL_USER, YEARS } from "./fixtures";

const CALENDAR: YearCalendar = {
  semesters: [{ id: "5", number: 1, startDate: "2025-11-01", endDate: "2026-03-31" }],
  periods: [{ id: "8", semesterId: "5", periodType: "MONTHLY_TEST", month: 12, nameKh: "ប្រឡងប្រចាំខែធ្នូ",
    nameEn: "December monthly test", sortOrder: 1, locked: false }],
};

const stub = (me = ADMIN, extra: Parameters<typeof routeFetch>[0] = []) => routeFetch([
  ["GET", "/api/v1/me", () => json(200, me)],
  ["GET", "/api/v1/academic-years", () => json(200, { items: YEARS })],
  ["GET", "/api/v1/academic-years/2/semesters", () => json(200, CALENDAR.semesters)],
  ["GET", "/api/v1/academic-years/2/assessment-periods", () => json(200, CALENDAR.periods)],
  ...extra,
]);

describe("CalendarTab", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("shows the current year's semesters and periods in the reader's language", async () => {
    stub();
    renderWithProviders(<CalendarTab />);
    expect(await screen.findByText("December monthly test")).toBeInTheDocument();
    expect(screen.getByText("December")).toBeInTheDocument();
  });

  it("adds a monthly test with suggested names; the month select is only for monthly tests", async () => {
    const fetch = stub(ADMIN, [["POST", "/api/v1/academic-years/2/assessment-periods", () => json(201, CALENDAR)]]);
    renderWithProviders(<CalendarTab />);
    const ui = userEvent.setup();
    await screen.findByText("December monthly test");
    await ui.click(screen.getByRole("button", { name: "Add assessment period" }));
    const dialog = await screen.findByRole("dialog");

    await ui.click(within(dialog).getByRole("combobox", { name: "Type" }));
    await ui.click(await screen.findByRole("option", { name: "Semester exam" }));
    expect(within(dialog).queryByRole("combobox", { name: "Month" })).not.toBeInTheDocument();
    await ui.click(within(dialog).getByRole("combobox", { name: "Type" }));
    await ui.click(await screen.findByRole("option", { name: "Monthly test" }));

    await ui.click(within(dialog).getByRole("combobox", { name: "Month" }));
    await ui.click(await screen.findByRole("option", { name: "January" }));
    expect(within(dialog).getByLabelText("Name (English)")).toHaveValue("January monthly test");
    expect(within(dialog).getByLabelText("Name (Khmer)")).toHaveValue("ប្រឡងប្រចាំខែមករា");
    await ui.click(within(dialog).getByRole("button", { name: "Create" }));

    await waitFor(() => expect(fetch.mock.calls.some(([, i]) => i?.method === "POST")).toBe(true));
    const post = fetch.mock.calls.find(([, i]) => i?.method === "POST")!;
    expect(JSON.parse(String(post[1]!.body))).toEqual({
      semesterId: 5, periodType: "MONTHLY_TEST", month: 1, nameKh: "ប្រឡងប្រចាំខែមករា", nameEn: "January monthly test",
    });
  });

  it("puts the server's semester problem on the start date", async () => {
    stub(ADMIN, [["POST", "/api/v1/academic-years/2/semesters", () => json(400, {
      code: "VALIDATION_FAILED", detail: "Check the fields.",
      errors: [{ field: "startDate", code: "INVALID", message: "Semesters must not overlap." }],
    })]]);
    renderWithProviders(<CalendarTab />);
    const ui = userEvent.setup();
    await screen.findByText("December monthly test");
    await ui.click(screen.getByRole("button", { name: "Add semester" }));
    const dialog = await screen.findByRole("dialog");
    await ui.type(within(dialog).getByLabelText("Start date"), "2026-03-01");
    await ui.type(within(dialog).getByLabelText("End date"), "2026-08-31");
    await ui.click(within(dialog).getByRole("button", { name: "Create" }));
    expect(await within(dialog).findByText("Semesters must not overlap.")).toBeInTheDocument();
  });

  it("is read-only for a school role", async () => {
    stub(SCHOOL_USER);
    renderWithProviders(<CalendarTab />);
    expect(await screen.findByText("December monthly test")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Add semester" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Add assessment period" })).not.toBeInTheDocument();
  });
});
