// req: FR-CLS-001 (classes by grade), API-CLS-01 (NO_CURRENT_YEAR), FR-AUTH-008 (CLASS_MANAGE), API §4 (?school=)
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { ClassListView } from "./class-list";
import { CLASS_LIST, GRADES, me, TRACKS, YEARS } from "./fixtures";

const nav = vi.hoisted(() => ({ params: new URLSearchParams(), replace: vi.fn(), push: vi.fn() }));
vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace: nav.replace, push: nav.push, back: vi.fn() }),
  useSearchParams: () => nav.params,
  usePathname: () => "/classes",
}));

const routes = (user: object, classes: () => Response) => routeFetch([
  ["GET", "/api/v1/me", () => json(200, user)],
  ["GET", "/api/v1/academic-years", () => json(200, YEARS)],
  ["GET", "/api/v1/grades", () => json(200, GRADES)],
  ["GET", "/api/v1/tracks", () => json(200, TRACKS)],
  ["GET", "/api/v1/schools/9/classes", classes],
  ["GET", "/api/v1/schools", () => json(200, {
    items: [{ id: "9", emisCode: null, nameKh: "សាលា ក", nameEn: null, districtId: "1", provinceId: "1", active: true }],
    page: { limit: 20, nextCursor: null, hasMore: false },
  })],
]);

describe("ClassListView", () => {
  beforeEach(() => {
    nav.params = new URLSearchParams();
    nav.replace.mockReset();
    nav.push.mockReset();
  });

  it("groups classes by grade and offers New class with CLASS_MANAGE", async () => {
    routes(me(["CLASS_MANAGE", "STUDENT_VIEW"]), () => json(200, CLASS_LIST));
    renderWithProviders(<ClassListView />);
    const grade7 = (await screen.findByText("Grade 7")).closest("[data-slot=card]") as HTMLElement;
    expect(within(grade7).getByRole("link", { name: "7A" })).toHaveAttribute("href", "/classes/50");
    expect(within(grade7).getByRole("link", { name: "7B" })).toBeInTheDocument();
    expect(within(grade7).getAllByText("សុខ ដារា").length).toBeGreaterThan(0);
    const grade10 = screen.getByText("Grade 10").closest("[data-slot=card]") as HTMLElement;
    expect(within(grade10).getByRole("link", { name: "10A" })).toBeInTheDocument();
    expect(within(grade10).getByText("Science")).toBeInTheDocument();
    expect(await screen.findByRole("button", { name: "New class" })).toBeInTheDocument();

    await userEvent.setup().click(within(grade7).getByText("Afternoon", { selector: "td" }));
    expect(nav.push).toHaveBeenCalledWith("/classes/51");
  });

  it("asks the server for the chosen year", async () => {
    const fetch = routes(me(["STUDENT_VIEW"]), () => json(200, CLASS_LIST));
    renderWithProviders(<ClassListView />);
    await screen.findByText("Grade 7");
    const ui = userEvent.setup();
    await ui.click(screen.getByRole("combobox", { name: "School year" }));
    await ui.click(await screen.findByRole("option", { name: "2025-2026" }));
    await waitFor(() => expect(fetch.mock.calls.some(([u]) => String(u).includes("academicYearId=2"))).toBe(true));
  });

  it("hides New class without CLASS_MANAGE and shows an empty year", async () => {
    routes(me(["STUDENT_VIEW"]), () => json(200, { academicYearId: "3", items: [] }));
    renderWithProviders(<ClassListView />);
    expect(await screen.findByText("No classes in this school year yet.")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "New class" })).not.toBeInTheDocument();
  });

  it("shows a notice when no year is current", async () => {
    routes(me(["CLASS_MANAGE"]), () => json(409, { code: "NO_CURRENT_YEAR", detail: "No current year." }));
    renderWithProviders(<ClassListView />);
    expect(await screen.findByText(/No school year has been set as current yet/)).toBeInTheDocument();
  });

  it("shows other errors as they come", async () => {
    routes(me(["CLASS_MANAGE"]), () => json(403, { code: "FORBIDDEN", detail: "Not allowed." }));
    renderWithProviders(<ClassListView />);
    expect(await screen.findByText("Not allowed.")).toBeInTheDocument();
  });

  it("lets a user without a school role pick the school first", async () => {
    const fetch = routes(me(["CLASS_MANAGE"], null), () => json(200, CLASS_LIST));
    renderWithProviders(<ClassListView />);
    const ui = userEvent.setup();
    // Only the school picker: no year select and no class request until a school is chosen.
    const picker = await screen.findByRole("combobox");
    expect(fetch.mock.calls.some(([u]) => String(u).includes("/classes"))).toBe(false);
    await ui.click(picker);
    await ui.click(await screen.findByRole("option", { name: "សាលា ក" }));
    expect(nav.replace).toHaveBeenCalledWith("/classes?school=9");
  });

  it("lists the chosen school's classes and keeps ?school= on links", async () => {
    nav.params = new URLSearchParams("school=9");
    routes(me(["CLASS_MANAGE"], null), () => json(200, CLASS_LIST));
    renderWithProviders(<ClassListView />);
    expect(await screen.findByRole("link", { name: "7A" })).toHaveAttribute("href", "/classes/50?school=9");
  });
});
