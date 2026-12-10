// req: FR-OPS-001, API-AUD-01/02 (S7-T11) — audit log by record and by user (at most 31 days), masked data shown
import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { page, queriesOf } from "@/app/(app)/fixtures";
import type { AuditLog } from "@/lib/types";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { AuditLogView, daysBetween, MAX_DAYS } from "./audit-log";

const PATH = "/api/v1/audit-logs";
const log = (over: Partial<AuditLog> = {}): AuditLog => ({
  id: "900", createdAt: "2026-12-09T10:15:00+07:00", userId: "42", userName: "Sok Dara", schoolId: "1",
  action: "UPDATE", tableName: "students", recordId: "1001", reason: "Wrong birth date",
  oldData: { birthDate: "2012-01-10", phone: "012***678" }, newData: { birthDate: "2012-10-01" }, ...over,
});

describe("daysBetween", () => {
  it("counts both ends", () => {
    expect(daysBetween("2026-12-01", "2026-12-01")).toBe(1);
    expect(daysBetween("2026-11-01", "2026-12-01")).toBe(31);
    expect(daysBetween("2026-11-01", "2026-12-02")).toBe(32);
  });
});

describe("AuditLogView", () => {
  it("finds the history of one record and shows who changed what, with the reason, before and after", async () => {
    const fetch = routeFetch([["GET", PATH, () => json(200, page([log(), log({ id: "901", userId: null, userName: null, action: "INSERT", reason: null, oldData: null })]))]]);
    renderWithProviders(<AuditLogView />);
    const ui = userEvent.setup();
    await ui.type(screen.getByLabelText("Record ID"), "1001");
    await ui.click(screen.getByRole("button", { name: "Search" }));
    expect(await screen.findByText("Reason: Wrong birth date")).toBeInTheDocument();
    expect(queriesOf(fetch, PATH)[0].get("tableName")).toBe("students");
    expect(queriesOf(fetch, PATH)[0].get("recordId")).toBe("1001");
    const [first, second] = screen.getAllByRole("listitem");
    expect(within(first).getByText("UPDATE")).toBeInTheDocument();
    expect(within(first).getByText("Students #1001")).toBeInTheDocument();
    expect(within(first).getByRole("button", { name: "Sok Dara (42)" })).toBeInTheDocument();
    expect(within(first).getByText("Before")).toBeInTheDocument();
    expect(within(first).getByText("012***678")).toBeInTheDocument();
    expect(within(first).getByText("2012-10-01")).toBeInTheDocument();
    expect(within(second).getByText("System")).toBeInTheDocument();
    expect(within(second).queryByText("Before")).not.toBeInTheDocument();
  });

  it("asks for a record ID in western or Khmer digits before searching", async () => {
    const fetch = routeFetch([["GET", PATH, () => json(200, page([]))]]);
    renderWithProviders(<AuditLogView />);
    const ui = userEvent.setup();
    await ui.click(screen.getByRole("button", { name: "Search" }));
    expect(screen.getByRole("alert")).toHaveTextContent("Please fill this in.");
    await ui.type(screen.getByLabelText("Record ID"), "abc");
    await ui.click(screen.getByRole("button", { name: "Search" }));
    expect(screen.getByRole("alert")).toHaveTextContent("This value is not valid.");
    expect(fetch).not.toHaveBeenCalled();
    await ui.clear(screen.getByLabelText("Record ID"));
    await ui.type(screen.getByLabelText("Record ID"), "១០០១");
    await ui.click(screen.getByRole("combobox", { name: "What" }));
    await ui.click(await screen.findByRole("option", { name: "Scores" }));
    await ui.click(screen.getByRole("button", { name: "Search" }));
    expect(await screen.findByText("No changes found.")).toBeInTheDocument();
    expect(queriesOf(fetch, PATH)[0].get("tableName")).toBe("scores");
    expect(queriesOf(fetch, PATH)[0].get("recordId")).toBe("1001");
  });

  it("searches one user's changes over at most 31 days", async () => {
    const fetch = routeFetch([["GET", PATH, () => json(200, page([log()]))]]);
    renderWithProviders(<AuditLogView />);
    const ui = userEvent.setup();
    await ui.click(screen.getByRole("tab", { name: "By user" }));
    const from = screen.getByLabelText("From") as HTMLInputElement;
    const to = screen.getByLabelText("To") as HTMLInputElement;
    expect(daysBetween(from.value, to.value)).toBe(MAX_DAYS);
    await ui.type(screen.getByLabelText("User ID"), "42");
    // one day too many: refused on the screen, nothing asked of the server
    await ui.clear(to);
    await ui.type(to, "2026-12-02");
    await ui.clear(from);
    await ui.type(from, "2026-11-01");
    await ui.click(screen.getByRole("button", { name: "Search" }));
    expect(screen.getByRole("alert")).toHaveTextContent("At most 31 days.");
    expect(fetch).not.toHaveBeenCalled();
    await ui.clear(to);
    await ui.type(to, "2026-12-01");
    await ui.click(screen.getByRole("button", { name: "Search" }));
    expect(await screen.findByText("Reason: Wrong birth date")).toBeInTheDocument();
    expect(Object.fromEntries(queriesOf(fetch, PATH)[0])).toMatchObject({ userId: "42", from: "2026-11-01", to: "2026-12-01" });
  });

  it("opens a user's last 31 days from their name in a result", async () => {
    const fetch = routeFetch([["GET", PATH, () => json(200, page([log()]))]]);
    renderWithProviders(<AuditLogView />);
    const ui = userEvent.setup();
    await ui.type(screen.getByLabelText("Record ID"), "1001");
    await ui.click(screen.getByRole("button", { name: "Search" }));
    await ui.click(await screen.findByRole("button", { name: "Sok Dara (42)" }));
    expect(screen.getByRole("tab", { name: "By user" })).toHaveAttribute("aria-selected", "true");
    expect(screen.getByLabelText("User ID")).toHaveValue("42");
    const q = queriesOf(fetch, PATH)[1];
    expect(q.get("userId")).toBe("42");
    expect(daysBetween(q.get("from")!, q.get("to")!)).toBe(MAX_DAYS);
  });

  it("shows the server's refusal", async () => {
    routeFetch([["GET", PATH, () => json(403, { code: "FORBIDDEN", detail: "Not your school" })]]);
    renderWithProviders(<AuditLogView />);
    const ui = userEvent.setup();
    await ui.type(screen.getByLabelText("Record ID"), "5");
    await ui.click(screen.getByRole("button", { name: "Search" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Not your school");
  });
});
