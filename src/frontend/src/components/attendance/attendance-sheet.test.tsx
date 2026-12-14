// req: S3-T08, FR-ATT-001..003, BR-023..025, NFR-USE-03 — teacher attendance sheet: tap to mark, notes, save once,
// "already taken" banner, read-only reasons, version conflict, Khmer digits.
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { AttendanceSheet, Me, SheetRow } from "@/lib/types";
import { AttendanceSheetView } from "./attendance-sheet";

const replace = vi.fn();
vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace, push: vi.fn() }),
  usePathname: () => "/attendance/classes/50",
}));

const TEACHER: Me = {
  id: "7", username: "t1", displayName: "Teacher", phone: null, email: null, preferredLanguage: "en",
  mustChangePassword: false, permissions: ["ATTENDANCE_TAKE", "ATTENDANCE_VIEW"],
  roles: [{ code: "TEACHER", nameKh: "គ្រូ", nameEn: "Teacher", scopeType: "SCHOOL", scopeId: "9" }],
};
const YEARS = { items: [{ id: "3", name: "2026-2027", startDate: "2026-11-01", endDate: "2027-08-31", current: true }] };

const row = (id: string, nameKh: string, nameLatin: string, status: SheetRow["status"] = "PRESENT", note: string | null = null): SheetRow =>
  ({ enrollmentId: id, studentId: `s${id}`, studentCode: `C${id}`, nameKh, nameLatin, gender: "F", status, note });

const SHEET: AttendanceSheet = {
  classId: "50", className: "7A", date: "2026-12-08", schoolDay: true, taken: false, version: null, takenAt: null,
  updatedAt: null, editable: true, notEditable: null,
  students: [row("1", "សុខ ដារា", "Sok Dara"), row("2", "ចាន់ វិបុល", "Chan Vibol"), row("3", "កែវ ស្រីនាង", "Keo Sreyneang")],
  totals: { students: 3, present: 3, late: 0, absentPermission: 0, absentNoPermission: 0 },
};

function stub(sheet: AttendanceSheet, onPut: (body: unknown) => Response = () => json(200, sheet)) {
  return routeFetch([
    ["GET", "/api/v1/me", () => json(200, TEACHER)],
    ["GET", "/api/v1/academic-years", () => json(200, YEARS)],
    ["GET", "/api/v1/auth/csrf", () => json(200, { token: "t" })],
    ["GET", "/api/v1/classes/50/attendance", () => json(200, sheet)],
    ["PUT", "/api/v1/classes/50/attendance", onPut],
  ]);
}

const puts = (fetch: ReturnType<typeof stub>) => fetch.mock.calls.filter((c) => (c[1] as RequestInit).method === "PUT");

describe("AttendanceSheetView", () => {
  // "Today" is 2026-12-08 in Phnom Penh (only Date is faked; timers stay real for user events)
  beforeEach(() => {
    replace.mockReset();
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(new Date("2026-12-08T03:00:00Z"));
  });
  afterEach(() => vi.useRealTimers());

  it("marks students with one tap each and saves only the late / absent ones", async () => {
    const saved: AttendanceSheet = {
      ...SHEET, taken: true, version: 1, takenAt: "2026-12-08T00:30:00Z", updatedAt: "2026-12-08T00:30:00Z",
      students: [row("1", "សុខ ដារា", "Sok Dara", "LATE"), row("2", "ចាន់ វិបុល", "Chan Vibol", "ABSENT_PERMISSION"),
        row("3", "កែវ ស្រីនាង", "Keo Sreyneang")],
    };
    const fetch = stub(SHEET, () => json(200, saved));
    const user = userEvent.setup();
    renderWithProviders(<AttendanceSheetView classId="50" date="2026-12-08" />);

    expect(await screen.findByRole("heading", { name: "7A" })).toBeInTheDocument();
    expect(screen.getByText(/Everyone is present/)).toBeInTheDocument();
    expect(screen.getByTestId("sheet-summary")).toHaveTextContent("3 students · 3 present · 0 late · 0 absent");

    await user.click(screen.getByRole("button", { name: "សុខ ដារា (Sok Dara): Present" }));
    await user.click(screen.getByRole("button", { name: "ចាន់ វិបុល (Chan Vibol): Present" }));
    await user.click(screen.getByRole("button", { name: "ចាន់ វិបុល (Chan Vibol): Late" }));
    expect(screen.getByRole("button", { name: "ចាន់ វិបុល (Chan Vibol): Absent with permission" })).toBeInTheDocument();
    expect(screen.getByTestId("sheet-summary")).toHaveTextContent("3 students · 1 present · 1 late · 1 absent");

    await user.click(screen.getByRole("button", { name: "Save attendance" }));
    expect(await screen.findByText("Attendance saved.")).toBeInTheDocument();
    const [put] = puts(fetch);
    expect(String(put[0])).toBe("/api/v1/classes/50/attendance?date=2026-12-08");
    expect(JSON.parse(String((put[1] as RequestInit).body))).toEqual({
      version: null,
      absences: [{ enrollmentId: "1", status: "LATE" }, { enrollmentId: "2", status: "ABSENT_PERMISSION" }],
    });
    expect(((put[1] as RequestInit).headers as Record<string, string>)["Idempotency-Key"]).toMatch(/^[0-9a-f-]{36}$/);

    // after saving: the banner says when, and Save waits for a change
    expect(await screen.findByText("Attendance was taken at 07:30. Saving replaces it.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Saved — no changes" })).toBeDisabled();
  });

  it("corrects a taken sheet with its version and keeps notes", async () => {
    const taken: AttendanceSheet = {
      ...SHEET, taken: true, version: 4, takenAt: "2026-12-08T00:30:00Z", updatedAt: "2026-12-08T01:05:00Z",
      students: [row("1", "សុខ ដារា", "Sok Dara", "ABSENT_PERMISSION", "sick"), row("2", "ចាន់ វិបុល", "Chan Vibol")],
    };
    let body: unknown;
    stub(taken, (b) => { body = b; return json(200, { ...taken, version: 5 }); });
    const user = userEvent.setup();
    renderWithProviders(<AttendanceSheetView classId="50" date="2026-12-08" />);

    expect(await screen.findByText("Attendance was taken at 08:05. Saving replaces it.")).toBeInTheDocument();
    expect(screen.getByRole("textbox", { name: "Note for សុខ ដារា (Sok Dara)" })).toHaveValue("sick");

    await user.click(screen.getByRole("button", { name: "ចាន់ វិបុល (Chan Vibol): Present" }));
    await user.click(screen.getByRole("button", { name: "Note for ចាន់ វិបុល (Chan Vibol)" }));
    await user.type(screen.getByRole("textbox", { name: "Note for ចាន់ វិបុល (Chan Vibol)" }), " bus late ");
    await user.click(screen.getByRole("button", { name: "Save changes" }));
    await waitFor(() => expect(body).toEqual({
      version: 4,
      absences: [
        { enrollmentId: "1", status: "ABSENT_PERMISSION", note: "sick" },
        { enrollmentId: "2", status: "LATE", note: "bus late" },
      ],
    }));
  });

  it("shows why a sheet is read-only and offers no Save", async () => {
    stub({ ...SHEET, editable: false, notEditable: "ATTENDANCE_TOO_OLD" });
    renderWithProviders(<AttendanceSheetView classId="50" date="2026-12-01" />);
    expect(await screen.findByTestId("not-editable")).toHaveTextContent(
      "Teachers can change attendance up to 3 days back. Ask the director to correct older days.");
    expect(screen.getByRole("button", { name: "សុខ ដារា (Sok Dara): Present" })).toBeDisabled();
    expect(screen.queryByRole("button", { name: "Save attendance" })).not.toBeInTheDocument();
    expect(screen.queryByText(/Everyone is present/)).not.toBeInTheDocument();
  });

  it("falls back to a general read-only text for an unknown reason", async () => {
    stub({ ...SHEET, editable: false, notEditable: "SOMETHING_NEW" });
    renderWithProviders(<AttendanceSheetView classId="50" date="2026-12-08" />);
    expect(await screen.findByTestId("not-editable")).toHaveTextContent("You can look at this attendance but not change it.");
  });

  it("reloads the sheet when someone else saved first", async () => {
    const fetch = stub(SHEET, () => json(409, { code: "VERSION_CONFLICT", detail: "Changed by someone else." }));
    const user = userEvent.setup();
    renderWithProviders(<AttendanceSheetView classId="50" date="2026-12-08" />);
    await user.click(await screen.findByRole("button", { name: "Save attendance" }));
    expect(await screen.findByText(/Someone else saved this class just now/)).toBeInTheDocument();
    await waitFor(() => expect(fetch.mock.calls.filter((c) => String(c[0]).startsWith("/api/v1/classes/50/attendance")
      && (c[1] as RequestInit).method === "GET")).toHaveLength(2));
    expect(puts(fetch)).toHaveLength(1);
  });

  it("shows other save errors with their code", async () => {
    stub(SHEET, () => json(422, { code: "STUDENT_NOT_IN_CLASS", detail: "Sok Dara was not in this class." }));
    const user = userEvent.setup();
    renderWithProviders(<AttendanceSheetView classId="50" date="2026-12-08" />);
    await user.click(await screen.findByRole("button", { name: "Save attendance" }));
    expect(await screen.findByText("Sok Dara was not in this class.")).toBeInTheDocument();
  });

  it("moves between days with the arrows and the date field", async () => {
    stub(SHEET);
    const user = userEvent.setup();
    renderWithProviders(<AttendanceSheetView classId="50" date="2026-12-08" />);
    await screen.findByRole("heading", { name: "7A" });
    const prev = screen.getByRole("button", { name: "Previous day" });
    await waitFor(() => expect(prev).toBeEnabled());
    await user.click(prev);
    expect(replace).toHaveBeenCalledWith("/attendance/classes/50?date=2026-12-07");
    expect(screen.getByTestId("sheet-date")).toHaveTextContent("08/12/2026");
  });

  it("shows an empty class and a load error with retry", async () => {
    stub({ ...SHEET, students: [] });
    renderWithProviders(<AttendanceSheetView classId="50" date="2026-12-08" />);
    expect(await screen.findByText("No students were in this class on this date.")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Save attendance" })).not.toBeInTheDocument();
  });

  it("offers to try again when the sheet cannot load", async () => {
    routeFetch([
      ["GET", "/api/v1/me", () => json(200, TEACHER)],
      ["GET", "/api/v1/academic-years", () => json(200, YEARS)],
      ["GET", "/api/v1/classes/50/attendance", () => json(403, { code: "FORBIDDEN", detail: "Not allowed." })],
    ]);
    renderWithProviders(<AttendanceSheetView classId="50" date="2026-12-08" />);
    expect(await screen.findByText("Not allowed.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Try again" })).toBeInTheDocument();
  });

  it("uses Khmer digits and Khmer status names on Khmer screens", async () => {
    stub({ ...SHEET, students: [row("1", "សុខ ដារា", "Sok Dara", "ABSENT_NO_PERMISSION")] });
    renderWithProviders(<AttendanceSheetView classId="50" date="2026-12-08" />, "km");
    const list = await screen.findByRole("list", { name: "7A" });
    // drawn with CSS from data attributes (WCAG 2.5.3: the visible text of the button is the name)
    expect(within(list).getByTestId("row-status")).toHaveAttribute("data-short", "ឥតច្បាប់");
    expect(within(list).getByTestId("row-number")).toHaveAttribute("data-n", "១");
    expect(screen.getByTestId("sheet-summary")).toHaveTextContent("សិស្ស ១ · មាន ០ · យឺត ០ · អវត្តមាន ១");
  });
});
