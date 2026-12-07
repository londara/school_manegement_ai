// req: FR-STU-001, FR-STU-002 (temporary IDs), FR-STU-008 (search), API-STU-01 (keyset list with filters)
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Me, StudentRow } from "@/lib/types";
import { currentQuery, meWith, page, queriesOf, SUPER_ADMIN } from "../fixtures";
import StudentsPage from "./page";

const push = vi.fn();
let search = "";
vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace: vi.fn(), push, back: vi.fn() }),
  useSearchParams: () => new URLSearchParams(search),
  usePathname: () => "/students",
}));

const row = (id: string, extra: Partial<StudentRow> = {}): StudentRow => ({
  id, studentCode: `2026-00${id}`, temporary: false, nameKh: `សិស្ស ${id}`, nameLatin: null, gender: "M",
  dateOfBirth: "2015-03-02", classId: null, className: null, gradeId: null, ...extra,
});
const DARA = row("1", { studentCode: "TMP-2026-0001", temporary: true, nameKh: "សុខ ដារា", nameLatin: "Sok Dara", gender: "F" });
const VEASNA = row("2", { nameKh: "ចាន់ វាសនា", className: "7A", classId: "70", gradeId: 7 });

const GRADES = [
  { id: "7", levelId: "2", nameKh: "ថ្នាក់ទី៧", nameEn: "Grade 7" },
  { id: "8", levelId: "2", nameKh: "ថ្នាក់ទី៨", nameEn: "Grade 8" },
];

type Routes = Parameters<typeof routeFetch>[0];
const routes = (me: Me, students: Routes[number][2], extra: Routes = []) => routeFetch([
  ["GET", "/api/v1/me", () => json(200, me)],
  ["GET", "/api/v1/grades", () => json(200, GRADES)],
  ["GET", /^\/api\/v1\/schools\/\d+\/students$/, students],
  ...extra,
]);

describe("Students page", () => {
  beforeEach(() => {
    push.mockReset();
    search = "";
  });

  it("lists the students of the user's school with their ID, class and the temporary-ID badge", async () => {
    routes(meWith(["STUDENT_EDIT"]), () => json(200, page([DARA, VEASNA])));
    renderWithProviders(<StudentsPage />);
    expect(screen.getByRole("heading", { level: 1, name: "Students" })).toBeInTheDocument();
    const link = await screen.findByRole("link", { name: "សុខ ដារា" });
    expect(link).toHaveAttribute("href", "/students/1");
    expect(screen.getByText("Sok Dara")).toBeInTheDocument();
    expect(screen.getAllByText("Temporary ID").length).toBeGreaterThan(0);
    expect(screen.getAllByText("TMP-2026-0001").length).toBeGreaterThan(0);
    expect(screen.getByText("Female")).toBeInTheDocument();
    expect(screen.getAllByText("02/03/2015")).toHaveLength(2);
    expect(screen.getByText("7A")).toBeInTheDocument();
    expect(screen.getByText("—")).toBeInTheDocument();
    // no "load more" on the last page
    expect(screen.queryByRole("button", { name: "Load more" })).not.toBeInTheDocument();
    // the user can add and import
    expect(screen.getByRole("link", { name: "New student" })).toHaveAttribute("href", "/students/new");
    expect(screen.getByRole("link", { name: "Import" })).toHaveAttribute("href", "/students/import");
  });

  it("opens a student when the row is clicked", async () => {
    routes(meWith(["STUDENT_EDIT"]), () => json(200, page([VEASNA])));
    renderWithProviders(<StudentsPage />);
    await userEvent.setup().click(await screen.findByText("7A"));
    expect(push).toHaveBeenCalledWith("/students/2");
  });

  it("hides add and import without STUDENT_EDIT", async () => {
    routes(meWith(["STUDENT_VIEW"]), () => json(200, page([VEASNA])));
    renderWithProviders(<StudentsPage />);
    await screen.findByText("ចាន់ វាសនា");
    expect(screen.queryByRole("link", { name: "New student" })).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Import" })).not.toBeInTheDocument();
  });

  it("sends the search (Khmer digits as Western) and the filters to the server", async () => {
    const fetch = routes(meWith(["STUDENT_EDIT"]), () => json(200, page([VEASNA])));
    renderWithProviders(<StudentsPage />);
    const ui = userEvent.setup();
    await screen.findByText("ចាន់ វាសនា");

    await ui.type(screen.getByRole("textbox", { name: "Search" }), " ០០២ ");
    await waitFor(() => expect(queriesOf(fetch, "/api/v1/schools/1/students").at(-1)!.get("q")).toBe("002"));

    await ui.click(screen.getByRole("combobox", { name: "Grade" }));
    await ui.click(await screen.findByRole("option", { name: "Grade 8" }));
    await waitFor(() => expect(queriesOf(fetch, "/api/v1/schools/1/students").at(-1)!.get("gradeId")).toBe("8"));

    await ui.click(screen.getByRole("combobox", { name: "Gender" }));
    await ui.click(await screen.findByRole("option", { name: "Female" }));
    await ui.click(screen.getByRole("switch", { name: "Temporary ID only" }));

    await waitFor(() => {
      const q = queriesOf(fetch, "/api/v1/schools/1/students").at(-1)!;
      expect(Object.fromEntries(q)).toEqual({ q: "002", gradeId: "8", gender: "F", temporaryOnly: "true", limit: "25" });
    });
    // the first request had no filters at all
    expect(Object.fromEntries(queriesOf(fetch, "/api/v1/schools/1/students")[0])).toEqual({ limit: "25" });
  });

  it("loads the next page with the cursor and appends it", async () => {
    const fetch = routes(meWith(["STUDENT_EDIT"]), () =>
      json(200, currentQuery().get("cursor") === "c2" ? page([VEASNA]) : page([DARA], "c2")));
    renderWithProviders(<StudentsPage />);
    await screen.findByText("សុខ ដារា");
    await userEvent.setup().click(screen.getByRole("button", { name: "Load more" }));
    expect(await screen.findByText("ចាន់ វាសនា")).toBeInTheDocument();
    expect(screen.getByText("សុខ ដារា")).toBeInTheDocument();
    expect(queriesOf(fetch, "/api/v1/schools/1/students")[1].get("cursor")).toBe("c2");
    expect(screen.queryByRole("button", { name: "Load more" })).not.toBeInTheDocument();
  });

  it("says when nothing is found", async () => {
    routes(meWith(["STUDENT_EDIT"]), () => json(200, page([])));
    renderWithProviders(<StudentsPage />);
    expect(await screen.findByText("Nothing found.")).toBeInTheDocument();
  });

  it("shows the server message when the list fails", async () => {
    routes(meWith(["STUDENT_EDIT"]), () => json(403, { code: "FORBIDDEN", detail: "You cannot see this school." }));
    renderWithProviders(<StudentsPage />);
    expect(await screen.findByText("You cannot see this school.")).toBeInTheDocument();
  });

  it("asks nationwide users for a school first, then keeps ?school= in the links", async () => {
    const fetch = routes(SUPER_ADMIN, () => json(200, page([VEASNA])), [
      ["GET", "/api/v1/schools", () => json(200, page([]))],
    ]);
    const { unmount } = renderWithProviders(<StudentsPage />);
    expect(await screen.findByText("Choose…", { selector: "p" })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "New student" })).not.toBeInTheDocument();
    expect(screen.queryByRole("table")).not.toBeInTheDocument();
    expect(queriesOf(fetch, "/api/v1/schools/1/students")).toHaveLength(0);
    unmount();

    search = "school=9";
    renderWithProviders(<StudentsPage />);
    expect(await screen.findByRole("link", { name: "ចាន់ វាសនា" })).toHaveAttribute("href", "/students/2?school=9");
    expect(screen.getByRole("link", { name: "New student" })).toHaveAttribute("href", "/students/new?school=9");
    expect(queriesOf(fetch, "/api/v1/schools/9/students")).toHaveLength(1);
  });

  it("shows student IDs and dates with Khmer digits in Khmer", async () => {
    routes(meWith(["STUDENT_EDIT"]), () => json(200, page([VEASNA])));
    renderWithProviders(<StudentsPage />, "km");
    const table = await screen.findByRole("table");
    await within(table).findByText("ចាន់ វាសនា");
    expect(within(table).getAllByText("២០២៦-០០២").length).toBeGreaterThan(0);
    expect(within(table).getByText("០២/០៣/២០១៥")).toBeInTheDocument();
  });
});
