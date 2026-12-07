// req: FR-ADM-005, BR-030, API-CAL-01/02 — years tab: create, overlap error, set current, read-only for school roles
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { ADMIN, SCHOOL_USER, YEARS } from "./fixtures";
import { YearsTab } from "./years-tab";

const stub = (me = ADMIN, extra: Parameters<typeof routeFetch>[0] = []) => routeFetch([
  ["GET", "/api/v1/me", () => json(200, me)],
  ["GET", "/api/v1/academic-years", () => json(200, { items: YEARS })],
  ...extra,
]);

describe("YearsTab", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("lists years with the current badge", async () => {
    stub();
    renderWithProviders(<YearsTab />);
    expect(await screen.findByText("2025-2026")).toBeInTheDocument();
    const current = screen.getByText("2025-2026").closest("tr")!;
    expect(within(current).getByText("Current")).toBeInTheDocument();
    const old = screen.getByText("2024-2025").closest("tr")!;
    expect(within(old).getByRole("button", { name: "Set as current" })).toBeInTheDocument();
  });

  it("creates a year with Khmer digits turned into Western ones", async () => {
    const fetch = stub(ADMIN, [
      ["POST", "/api/v1/academic-years", (b) => json(201, { id: "3", current: false, ...(b as object) })],
    ]);
    renderWithProviders(<YearsTab />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "New year" }));
    const dialog = await screen.findByRole("dialog");
    await ui.type(within(dialog).getByLabelText("Year"), "២០២៦-២០២៧");
    await ui.type(within(dialog).getByLabelText("Start date"), "2026-11-01");
    await ui.type(within(dialog).getByLabelText("End date"), "2027-08-31");
    await ui.click(within(dialog).getByRole("button", { name: "Create" }));

    await waitFor(() => expect(fetch.mock.calls.some(([, i]) => i?.method === "POST")).toBe(true));
    const post = fetch.mock.calls.find(([, i]) => i?.method === "POST")!;
    expect(JSON.parse(String(post[1]!.body))).toEqual({ name: "2026-2027", startDate: "2026-11-01", endDate: "2027-08-31" });
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
  });

  it("checks the name format before sending", async () => {
    const fetch = stub();
    renderWithProviders(<YearsTab />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "New year" }));
    const dialog = await screen.findByRole("dialog");
    await ui.type(within(dialog).getByLabelText("Year"), "2026");
    await ui.click(within(dialog).getByRole("button", { name: "Create" }));
    expect(await within(dialog).findByText("Write the year as 2025-2026.")).toBeInTheDocument();
    expect(fetch.mock.calls.some(([, i]) => i?.method === "POST")).toBe(false);
  });

  it("shows the overlap error from the server in the dialog", async () => {
    stub(ADMIN, [["POST", "/api/v1/academic-years", () =>
      json(409, { code: "ACADEMIC_YEAR_OVERLAP", detail: "This year overlaps 2025-2026." })]]);
    renderWithProviders(<YearsTab />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "New year" }));
    const dialog = await screen.findByRole("dialog");
    await ui.type(within(dialog).getByLabelText("Year"), "2026-2027");
    await ui.type(within(dialog).getByLabelText("Start date"), "2026-05-01");
    await ui.type(within(dialog).getByLabelText("End date"), "2027-04-30");
    await ui.click(within(dialog).getByRole("button", { name: "Create" }));
    expect(await within(dialog).findByText("This year overlaps 2025-2026.")).toBeInTheDocument();
    expect(within(dialog).getByLabelText("Start date")).toHaveAttribute("aria-invalid", "true");
  });

  it("sets another year as current after confirming", async () => {
    const fetch = stub(ADMIN, [["POST", "/api/v1/academic-years/1/set-current", () => json(200, { ...YEARS[1], current: true })]]);
    renderWithProviders(<YearsTab />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Set as current" }));
    await ui.click(await screen.findByRole("button", { name: "Yes" }));
    await waitFor(() => expect(fetch.mock.calls.some(([u]) => u === "/api/v1/academic-years/1/set-current")).toBe(true));
  });

  it("is read-only for a school role", async () => {
    stub(SCHOOL_USER);
    renderWithProviders(<YearsTab />);
    expect(await screen.findByText("2024-2025")).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole("button", { name: "New year" })).not.toBeInTheDocument());
    expect(screen.queryByRole("button", { name: "Set as current" })).not.toBeInTheDocument();
  });

  it("shows Khmer digits on Khmer screens", async () => {
    stub();
    renderWithProviders(<YearsTab />, "km");
    expect(await screen.findByText("២០២៥-២០២៦")).toBeInTheDocument();
  });
});
