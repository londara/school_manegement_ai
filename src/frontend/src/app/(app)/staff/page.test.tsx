// req: FR-ADM-004, API-STF-01 (current staff of a school, keyset paged), API-STF-05 (add from another school)
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Me, StaffRow } from "@/lib/types";
import { currentQuery, meWith, page, queriesOf, SUPER_ADMIN } from "../fixtures";
import StaffPage from "./page";

const push = vi.fn();
let search = "";
vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace: vi.fn(), push, back: vi.fn() }),
  useSearchParams: () => new URLSearchParams(search),
  usePathname: () => "/staff",
}));

const SOTHEA: StaffRow = {
  assignmentId: "5", staffId: "21", staffCode: "T-001", nameKh: "កែវ សុធា", nameLatin: "Keo Sothea", gender: "F",
  position: "TEACHER", startDate: "2026-11-01", hasLogin: true,
};
const BOPHA: StaffRow = {
  assignmentId: "6", staffId: "22", staffCode: null, nameKh: "ម៉ៅ បុប្ផា", nameLatin: null, gender: "F",
  position: "LIBRARIAN", startDate: "2025-01-15", hasLogin: false,
};

type Routes = Parameters<typeof routeFetch>[0];
const routes = (me: Me, staff: Routes[number][2], extra: Routes = []) => routeFetch([
  ["GET", "/api/v1/me", () => json(200, me)],
  ["GET", /^\/api\/v1\/schools\/\d+\/staff$/, staff],
  ...extra,
]);

describe("Staff page", () => {
  beforeEach(() => {
    push.mockReset();
    search = "";
  });

  it("lists the staff with position, code, start date and login badge", async () => {
    routes(meWith(["STAFF_MANAGE"]), () => json(200, page([SOTHEA, BOPHA])));
    renderWithProviders(<StaffPage />);
    expect(screen.getByRole("heading", { level: 1, name: "Staff" })).toBeInTheDocument();
    expect(await screen.findByRole("link", { name: "កែវ សុធា" })).toHaveAttribute("href", "/staff/21");
    expect(screen.getByText("Keo Sothea")).toBeInTheDocument();
    expect(screen.getAllByText("Teacher")).toHaveLength(2); // mobile line + column
    expect(screen.getByText("T-001")).toBeInTheDocument();
    expect(screen.getByText("—")).toBeInTheDocument();
    expect(screen.getByText("01/11/2026")).toBeInTheDocument();
    expect(screen.getAllByText("Has login")).toHaveLength(2); // hidden column title + one badge
    expect(screen.getByRole("link", { name: "New staff member" })).toHaveAttribute("href", "/staff/new");
    expect(screen.getByRole("link", { name: "Import" })).toHaveAttribute("href", "/staff/import");
    expect(screen.getByRole("button", { name: "Add from another school" })).toBeInTheDocument();
  });

  it("opens a staff member when the row is clicked", async () => {
    routes(meWith(["STAFF_MANAGE"]), () => json(200, page([BOPHA])));
    renderWithProviders(<StaffPage />);
    await userEvent.setup().click(await screen.findByText("15/01/2025"));
    expect(push).toHaveBeenCalledWith("/staff/22");
  });

  it("hides the manage buttons without STAFF_MANAGE", async () => {
    routes(meWith(["STAFF_VIEW"]), () => json(200, page([SOTHEA])));
    renderWithProviders(<StaffPage />);
    await screen.findByText("Keo Sothea");
    expect(screen.queryByRole("link", { name: "New staff member" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Add from another school" })).not.toBeInTheDocument();
  });

  it("searches and filters by position", async () => {
    const fetch = routes(meWith(["STAFF_MANAGE"]), () => json(200, page([SOTHEA])));
    renderWithProviders(<StaffPage />);
    const ui = userEvent.setup();
    await screen.findByText("Keo Sothea");
    await ui.type(screen.getByRole("textbox", { name: "Search" }), "T-០០១");
    await ui.click(screen.getByRole("combobox", { name: "Position" }));
    await ui.click(await screen.findByRole("option", { name: "Librarian" }));
    await waitFor(() => expect(Object.fromEntries(queriesOf(fetch, "/api/v1/schools/1/staff").at(-1)!))
      .toEqual({ q: "T-001", position: "LIBRARIAN", limit: "25" }));
  });

  it("loads more, says when nothing is found and shows errors", async () => {
    const fetch = routes(meWith(["STAFF_MANAGE"]), () =>
      json(200, currentQuery().get("cursor") === "n2" ? page([BOPHA]) : page([SOTHEA], "n2")));
    const view = renderWithProviders(<StaffPage />);
    const ui = userEvent.setup();
    await screen.findByText("Keo Sothea");
    await ui.click(screen.getByRole("button", { name: "Load more" }));
    expect(await screen.findByText("ម៉ៅ បុប្ផា")).toBeInTheDocument();
    expect(queriesOf(fetch, "/api/v1/schools/1/staff")[1].get("cursor")).toBe("n2");
    view.unmount();

    routes(meWith(["STAFF_MANAGE"]), () => json(200, page([])));
    const empty = renderWithProviders(<StaffPage />);
    expect(await screen.findByText("Nothing found.")).toBeInTheDocument();
    empty.unmount();

    routes(meWith(["STAFF_MANAGE"]), () => { throw new TypeError("Failed to fetch"); });
    renderWithProviders(<StaffPage />);
    expect(await screen.findByText("Cannot reach the server. Please check your internet and try again.")).toBeInTheDocument();
  });

  it("asks nationwide users for a school and keeps ?school= in links", async () => {
    search = "school=9";
    routes(SUPER_ADMIN, () => json(200, page([SOTHEA])), [["GET", "/api/v1/schools", () => json(200, page([]))]]);
    renderWithProviders(<StaffPage />);
    expect(await screen.findByRole("link", { name: "កែវ សុធា" })).toHaveAttribute("href", "/staff/21?school=9");
    expect(screen.getByRole("link", { name: "Import" })).toHaveAttribute("href", "/staff/import?school=9");
    expect(screen.getByText("Choose…", { selector: "p" })).toBeInTheDocument();
  });

  it("shows codes and dates with Khmer digits in Khmer", async () => {
    routes(meWith(["STAFF_MANAGE"]), () => json(200, page([SOTHEA])));
    renderWithProviders(<StaffPage />, "km");
    expect(await screen.findByText("T-០០១")).toBeInTheDocument();
    expect(screen.getByText("០១/១១/២០២៦")).toBeInTheDocument();
  });
});
