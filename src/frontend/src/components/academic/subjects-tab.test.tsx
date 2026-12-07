// req: FR-ADM-007, API-CUR-01/02 — subjects tab: create, rename with version, activate / deactivate
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { ADMIN, SCHOOL_USER } from "./fixtures";
import { SubjectsTab } from "./subjects-tab";

const MATH = { id: "11", code: "MATH", nameKh: "គណិតវិទ្យា", nameEn: "Mathematics", active: true, version: 3 };

const stub = (me = ADMIN, extra: Parameters<typeof routeFetch>[0] = []) => routeFetch([
  ["GET", "/api/v1/me", () => json(200, me)],
  ["GET", "/api/v1/subjects", () => json(200, { items: [MATH] })],
  ...extra,
]);

describe("SubjectsTab", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("creates a subject with an upper-case code", async () => {
    const fetch = stub(ADMIN, [["POST", "/api/v1/subjects", (b) => json(201, { id: "12", active: true, version: 0, ...(b as object) })]]);
    renderWithProviders(<SubjectsTab />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "New subject" }));
    const dialog = await screen.findByRole("dialog");
    await ui.type(within(dialog).getByLabelText("Code"), "phys");
    await ui.type(within(dialog).getByLabelText("Name (Khmer)"), "រូបវិទ្យា");
    await ui.type(within(dialog).getByLabelText("Name (English)"), "Physics");
    await ui.click(within(dialog).getByRole("button", { name: "Create" }));
    await waitFor(() => expect(fetch.mock.calls.some(([, i]) => i?.method === "POST")).toBe(true));
    const post = fetch.mock.calls.find(([, i]) => i?.method === "POST")!;
    expect(JSON.parse(String(post[1]!.body))).toEqual({ code: "PHYS", nameKh: "រូបវិទ្យា", nameEn: "Physics" });
  });

  it("renames with only the changed name and the version", async () => {
    const fetch = stub(ADMIN, [["PATCH", "/api/v1/subjects/11", () => json(200, { ...MATH, nameEn: "Maths", version: 4 })]]);
    renderWithProviders(<SubjectsTab />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Edit MATH" }));
    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByLabelText("Code")).toBeDisabled();
    const nameEn = within(dialog).getByLabelText("Name (English)");
    await ui.clear(nameEn);
    await ui.type(nameEn, "Maths");
    await ui.click(within(dialog).getByRole("button", { name: "Save" }));
    await waitFor(() => expect(fetch.mock.calls.some(([, i]) => i?.method === "PATCH")).toBe(true));
    const patch = fetch.mock.calls.find(([, i]) => i?.method === "PATCH")!;
    expect(JSON.parse(String(patch[1]!.body))).toEqual({ version: 3, nameEn: "Maths" });
  });

  it("deactivates a subject with its version", async () => {
    const fetch = stub(ADMIN, [["PATCH", "/api/v1/subjects/11", () => json(200, { ...MATH, active: false, version: 4 })]]);
    renderWithProviders(<SubjectsTab />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("switch", { name: "MATH is active" }));
    await waitFor(() => expect(fetch.mock.calls.some(([, i]) => i?.method === "PATCH")).toBe(true));
    const patch = fetch.mock.calls.find(([, i]) => i?.method === "PATCH")!;
    expect(JSON.parse(String(patch[1]!.body))).toEqual({ version: 3, isActive: false });
  });

  it("is read-only for a school role", async () => {
    stub(SCHOOL_USER);
    renderWithProviders(<SubjectsTab />);
    expect(await screen.findByText("Mathematics")).toBeInTheDocument();
    expect(screen.getByText("Active")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "New subject" })).not.toBeInTheDocument();
    expect(screen.queryByRole("switch")).not.toBeInTheDocument();
  });
});
