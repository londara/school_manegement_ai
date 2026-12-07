// req: S1-T15, FR-ORG-001, API-SCH-01 (keyset list in scope), NFR-PERF (25 rows per page, no COUNT)
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Me, SchoolRow } from "@/lib/types";
import { currentQuery, meWith, page, queriesOf, SUPER_ADMIN } from "../fixtures";
import SchoolsPage from "./page";

const push = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ replace: vi.fn(), push, back: vi.fn() }) }));

const A: SchoolRow = { id: "1", emisCode: "120101", nameKh: "សាលា ក", nameEn: "School A", districtId: "101", provinceId: "12", active: true };
const B: SchoolRow = { id: "2", emisCode: null, nameKh: "សាលា ខ", nameEn: null, districtId: "201", provinceId: "13", active: false };

type Routes = Parameters<typeof routeFetch>[0];
const routes = (me: Me, schools: Routes[number][2]) => routeFetch([
  ["GET", "/api/v1/me", () => json(200, me)],
  ["GET", "/api/v1/provinces", () => json(200, [
    { id: "12", parentId: null, code: "12", nameKh: "ភ្នំពេញ", nameEn: "Phnom Penh" },
    { id: "13", parentId: null, code: "13", nameKh: "កណ្ដាល", nameEn: "Kandal" },
  ])],
  ["GET", "/api/v1/provinces/12/districts", () => json(200, [{ id: "101", parentId: "12", code: "1201", nameKh: "ដូនពេញ", nameEn: "Doun Penh" }])],
  ["GET", "/api/v1/schools", schools],
]);

describe("Schools page", () => {
  beforeEach(() => push.mockReset());

  it("lists schools with EMIS code, province and status; super admin may add", async () => {
    routes(SUPER_ADMIN, () => json(200, page([A, B])));
    renderWithProviders(<SchoolsPage />);
    expect(await screen.findByRole("link", { name: "សាលា ក" })).toHaveAttribute("href", "/schools/1");
    expect(screen.getByText("School A")).toBeInTheDocument();
    expect(screen.getByText("120101")).toBeInTheDocument();
    expect(screen.getByText("—")).toBeInTheDocument();
    expect(await screen.findByText("Phnom Penh")).toBeInTheDocument();
    expect(screen.getByText("Kandal")).toBeInTheDocument();
    expect(screen.getByText("Inactive")).toBeInTheDocument();
    expect(await screen.findByRole("link", { name: "New school" })).toHaveAttribute("href", "/schools/new");
  });

  it("has no add button without SCHOOL_MANAGE and opens a school on row click", async () => {
    routes(meWith(["REPORT_VIEW_DISTRICT"]), () => json(200, page([A])));
    renderWithProviders(<SchoolsPage />);
    await userEvent.setup().click(await screen.findByText("120101"));
    expect(push).toHaveBeenCalledWith("/schools/1");
    expect(screen.queryByRole("link", { name: "New school" })).not.toBeInTheDocument();
  });

  it("filters by search, province, district and status; a new province clears the district", async () => {
    const fetch = routes(SUPER_ADMIN, () => json(200, page([A])));
    renderWithProviders(<SchoolsPage />);
    const ui = userEvent.setup();
    await screen.findByText("School A");
    const last = () => Object.fromEntries(queriesOf(fetch, "/api/v1/schools").at(-1)!);

    await ui.type(screen.getByRole("textbox", { name: "Search" }), "១២០");
    // the province and district filters have no accessible name (see report), so they are found by position
    await ui.click(screen.getAllByRole("combobox")[0]);
    await ui.click(await screen.findByRole("option", { name: "Phnom Penh" }));
    await waitFor(() => expect(screen.getAllByRole("combobox")).toHaveLength(3));
    await ui.click(screen.getAllByRole("combobox")[1]);
    await ui.click(await screen.findByRole("option", { name: "Doun Penh" }));
    await ui.click(screen.getByRole("combobox", { name: "Status" }));
    await ui.click(await screen.findByRole("option", { name: "Active" }));
    await waitFor(() => expect(last()).toEqual({ q: "120", provinceId: "12", districtId: "101", isActive: "true", limit: "25" }));

    await ui.click(screen.getAllByRole("combobox")[0]);
    await ui.click(await screen.findByRole("option", { name: "Kandal" }));
    await waitFor(() => expect(last()).toEqual({ q: "120", provinceId: "13", isActive: "true", limit: "25" }));
  });

  it("loads more, says when nothing is found, and shows errors", async () => {
    const fetch = routes(SUPER_ADMIN, () =>
      json(200, currentQuery().get("cursor") === "s2" ? page([B]) : page([A], "s2")));
    const view = renderWithProviders(<SchoolsPage />);
    await screen.findByText("School A");
    await userEvent.setup().click(screen.getByRole("button", { name: "Load more" }));
    expect(await screen.findByText("សាលា ខ")).toBeInTheDocument();
    expect(queriesOf(fetch, "/api/v1/schools")[1].get("cursor")).toBe("s2");
    view.unmount();

    routes(SUPER_ADMIN, () => json(200, page([])));
    const empty = renderWithProviders(<SchoolsPage />);
    expect(await screen.findByText("Nothing found.")).toBeInTheDocument();
    empty.unmount();

    routes(SUPER_ADMIN, () => json(500, { code: "INTERNAL_ERROR", detail: "Something went wrong." }));
    renderWithProviders(<SchoolsPage />);
    expect(await screen.findByText("Something went wrong.")).toBeInTheDocument();
  });

  it("shows EMIS codes with Khmer digits and Khmer province names in Khmer", async () => {
    routes(SUPER_ADMIN, () => json(200, page([A])));
    renderWithProviders(<SchoolsPage />, "km");
    expect(await screen.findByText("១២០១០១")).toBeInTheDocument();
    expect(await screen.findByText("ភ្នំពេញ")).toBeInTheDocument();
  });
});
