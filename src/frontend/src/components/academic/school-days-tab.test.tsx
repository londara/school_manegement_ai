// req: S3-T05/T09, API-CAL-08/09 — school week (nationwide SYSTEM_ADMIN) and holidays (nationwide CALENDAR_MANAGE);
// school roles only read.
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Me, SchoolCalendar } from "@/lib/types";
import { SchoolDaysTab } from "./school-days-tab";

const ADMIN: Me = {
  id: "1", username: "admin", displayName: "Admin", phone: null, email: null, preferredLanguage: "en",
  mustChangePassword: false, permissions: ["SYSTEM_ADMIN", "CALENDAR_MANAGE"],
  roles: [{ code: "SUPER_ADMIN", nameKh: "x", nameEn: "Super admin", scopeType: "SYSTEM", scopeId: null }],
};
const DIRECTOR: Me = {
  ...ADMIN, permissions: ["CALENDAR_MANAGE"],
  roles: [{ code: "SCHOOL_DIRECTOR", nameKh: "x", nameEn: "Director", scopeType: "SCHOOL", scopeId: "9" }],
};
const CAL: SchoolCalendar = {
  weekDays: [1, 2, 3, 4, 5, 6],
  holidays: [
    { id: "2", date: "2027-01-07", nameKh: "ទិវាជ័យជម្នះ", nameEn: "Victory Day" },
    { id: "1", date: "2026-12-10", nameKh: "ទិវាសិទ្ធិមនុស្ស", nameEn: "Human Rights Day" },
  ],
};

function stub(me: Me, extra: Parameters<typeof routeFetch>[0] = []) {
  return routeFetch([
    ["GET", "/api/v1/me", () => json(200, me)],
    ["GET", "/api/v1/auth/csrf", () => json(200, { token: "t" })],
    ["GET", "/api/v1/school-days", () => json(200, CAL)],
    ...extra,
  ]);
}

describe("SchoolDaysTab", () => {
  it("lets the super admin change the school week", async () => {
    let sent: unknown;
    stub(ADMIN, [["PUT", "/api/v1/school-days/week", (b) => { sent = b; return json(200, { ...CAL, weekDays: [1, 2, 3, 4, 5] }); }]]);
    const user = userEvent.setup();
    renderWithProviders(<SchoolDaysTab />);
    const saturday = await screen.findByRole("checkbox", { name: "Saturday" });
    expect(saturday).toBeChecked();
    expect(screen.getByRole("checkbox", { name: "Sunday" })).not.toBeChecked();
    const save = screen.getByRole("button", { name: "Save" });
    expect(save).toBeDisabled();
    await user.click(saturday);
    await user.click(save);
    await waitFor(() => expect(sent).toEqual({ weekDays: [1, 2, 3, 4, 5] }));
    expect(await screen.findByText("School week saved.")).toBeInTheDocument();
  });

  it("does not allow an empty week", async () => {
    stub(ADMIN);
    const user = userEvent.setup();
    renderWithProviders(<SchoolDaysTab />);
    await screen.findByRole("checkbox", { name: "Monday" });
    for (const d of ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"]) {
      await user.click(screen.getByRole("checkbox", { name: d }));
    }
    expect(screen.getByText("Choose at least one day.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Save" })).toBeDisabled();
  });

  it("lists holidays by date and adds and deletes them", async () => {
    let added: unknown;
    const fetch = stub(ADMIN, [
      ["POST", "/api/v1/holidays", (b) => { added = b; return json(201, CAL); }],
      ["DELETE", "/api/v1/holidays/1", () => json(200, CAL)],
    ]);
    const user = userEvent.setup();
    renderWithProviders(<SchoolDaysTab />);
    await screen.findByText("Human Rights Day");
    const rows = screen.getAllByRole("row");
    expect(rows[1]).toHaveTextContent("10/12/2026Human Rights Day");
    expect(rows[2]).toHaveTextContent("07/01/2027Victory Day");

    await user.click(screen.getByRole("button", { name: "Add holiday" }));
    const dialog = await screen.findByRole("dialog");
    await user.click(within(dialog).getByRole("button", { name: "Create" }));
    expect(await within(dialog).findAllByText("Please fill this in.")).toHaveLength(3);
    fireEvent.change(within(dialog).getByLabelText("Date"), { target: { value: "2027-04-14" } });
    await user.type(within(dialog).getByLabelText("Name (Khmer)"), "បុណ្យចូលឆ្នាំ");
    await user.type(within(dialog).getByLabelText("Name (English)"), "Khmer New Year");
    await user.click(within(dialog).getByRole("button", { name: "Create" }));
    await waitFor(() => expect(added).toEqual({ date: "2027-04-14", nameKh: "បុណ្យចូលឆ្នាំ", nameEn: "Khmer New Year" }));
    expect(await screen.findByText("Holiday added.")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Delete Human Rights Day" }));
    await user.click(await screen.findByRole("button", { name: "Yes" }));
    expect(await screen.findByText("Holiday deleted.")).toBeInTheDocument();
    expect(fetch.mock.calls.some((c) => (c[1] as RequestInit).method === "DELETE")).toBe(true);
  });

  it("is read-only for school roles", async () => {
    stub(DIRECTOR);
    renderWithProviders(<SchoolDaysTab />, "km");
    expect(await screen.findByRole("checkbox", { name: "សៅរ៍" })).toBeDisabled();
    expect(screen.queryByRole("button", { name: "រក្សាទុក" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "បន្ថែមថ្ងៃឈប់សម្រាក" })).not.toBeInTheDocument();
    expect(screen.getByText("១០/១២/២០២៦")).toBeInTheDocument();
    expect(screen.getByText("ទិវាសិទ្ធិមនុស្ស")).toBeInTheDocument();
  });
});
