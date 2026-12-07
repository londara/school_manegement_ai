// req: FR-STU-004, BR-005 (main contact), API-STU-07 (link), API-STU-08 (unlink), API-STU-09 (edit with version)
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Guardian } from "@/lib/types";
import { GuardiansPanel } from "./guardians-panel";

const FATHER: Guardian = {
  id: "32", nameKh: "សុខ វិចិត្រ", nameLatin: "Sok Vichet", gender: "M", phone: "012 345 678", occupation: "Farmer",
  relationship: "FATHER", primary: false, hasLogin: true, version: 1,
};
const LIST = "/api/v1/students/55/guardians";

const calls = (fetch: ReturnType<typeof routeFetch>, method: string, url?: string) =>
  fetch.mock.calls.filter(([u, i]) => (i?.method ?? "GET") === method && (!url || u === url));
const body = (call: unknown[]) => JSON.parse(String((call[1] as RequestInit).body));

describe("GuardiansPanel actions", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("shows the guardian's details and the empty / error states", async () => {
    routeFetch([["GET", LIST, () => json(200, [FATHER])]]);
    const { unmount } = renderWithProviders(<GuardiansPanel studentId="55" canEdit />);
    expect(await screen.findByText("Has parent login")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: /012 345 678/ })).toHaveAttribute("href", "tel:012345678");
    expect(screen.getByText("ID 32")).toBeInTheDocument();
    unmount();

    routeFetch([["GET", LIST, () => json(200, [])]]);
    const empty = renderWithProviders(<GuardiansPanel studentId="55" canEdit />);
    expect(await screen.findByText("No parent or guardian yet.")).toBeInTheDocument();
    empty.unmount();

    routeFetch([["GET", LIST, () => json(403, { code: "FORBIDDEN", detail: "You may not see this student." })]]);
    renderWithProviders(<GuardiansPanel studentId="55" canEdit />);
    expect(await screen.findByText("You may not see this student.")).toBeInTheDocument();
  });

  it("edits a guardian with the version and clears an emptied phone", async () => {
    let version = 1;
    const fetch = routeFetch([
      ["GET", LIST, () => json(200, [{ ...FATHER, version, phone: version > 1 ? null : FATHER.phone }])],
      ["PATCH", "/api/v1/guardians/32", () => { version = 2; return json(200, {}); }],
    ]);
    renderWithProviders(<GuardiansPanel studentId="55" canEdit />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Edit សុខ វិចិត្រ" }));
    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByLabelText(/Name \(Latin letters\)/)).toHaveValue("Sok Vichet");
    await ui.clear(within(dialog).getByLabelText(/Phone/));
    await ui.clear(within(dialog).getByLabelText(/Occupation/));
    await ui.type(within(dialog).getByLabelText(/Occupation/), "Teacher");
    await ui.click(within(dialog).getByRole("button", { name: "Save" }));

    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(body(calls(fetch, "PATCH")[0])).toEqual({ version: 1, phone: "", occupation: "Teacher" });
    await waitFor(() => expect(screen.queryByText(/012 345 678/)).not.toBeInTheDocument());
  });

  it("shows VERSION_CONFLICT and reloads the guardians", async () => {
    const fetch = routeFetch([
      ["GET", LIST, () => json(200, [FATHER])],
      ["PATCH", "/api/v1/guardians/32", () =>
        json(409, { code: "VERSION_CONFLICT", detail: "Someone else changed this guardian." })],
    ]);
    renderWithProviders(<GuardiansPanel studentId="55" canEdit />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Edit សុខ វិចិត្រ" }));
    const dialog = await screen.findByRole("dialog");
    await ui.type(within(dialog).getByLabelText("Name (Khmer)"), "ា");
    await ui.click(within(dialog).getByRole("button", { name: "Save" }));
    expect(await screen.findByText("Someone else changed this guardian.")).toBeInTheDocument();
    await waitFor(() => expect(calls(fetch, "GET", LIST).length).toBeGreaterThanOrEqual(2));
    expect(screen.getByRole("dialog")).toBeInTheDocument();
  });

  it("unlinks after confirmation", async () => {
    let linked = true;
    const fetch = routeFetch([
      ["GET", LIST, () => json(200, linked ? [FATHER] : [])],
      ["DELETE", `${LIST}/32`, () => { linked = false; return json(204, null); }],
    ]);
    renderWithProviders(<GuardiansPanel studentId="55" canEdit />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Unlink" }));
    expect(await screen.findByRole("alertdialog", { name: /Unlink សុខ វិចិត្រ from this student\?/ })).toBeInTheDocument();
    await ui.click(screen.getByRole("button", { name: "Yes" }));
    expect(await screen.findByText("No parent or guardian yet.")).toBeInTheDocument();
    expect(calls(fetch, "DELETE")).toHaveLength(1);
  });

  it("makes a guardian the main contact when there is none", async () => {
    const fetch = routeFetch([
      ["GET", LIST, () => json(200, [FATHER])],
      ["DELETE", `${LIST}/32`, () => json(204, null)],
      ["POST", LIST, () => json(201, [{ ...FATHER, primary: true }])],
    ]);
    renderWithProviders(<GuardiansPanel studentId="55" canEdit />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Make main contact" }));
    expect(await screen.findByText("Main contact")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Make main contact" })).not.toBeInTheDocument();
    expect(calls(fetch, "DELETE")).toHaveLength(1);
    expect(body(calls(fetch, "POST")[0])).toEqual({ guardianId: 32, relationship: "FATHER", isPrimary: true });
  });

  it("restores the link when making the main contact fails", async () => {
    let posts = 0;
    const fetch = routeFetch([
      ["GET", LIST, () => json(200, [FATHER])],
      ["DELETE", `${LIST}/32`, () => json(204, null)],
      ["POST", LIST, () => (++posts === 1
        ? json(409, { code: "PRIMARY_GUARDIAN_EXISTS", detail: "This student already has a main contact." })
        : json(201, [FATHER]))],
    ]);
    renderWithProviders(<GuardiansPanel studentId="55" canEdit />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Make main contact" }));
    expect(await screen.findByText("This student already has a main contact.")).toBeInTheDocument();
    const [, restore] = calls(fetch, "POST");
    expect(body(restore)).toEqual({ guardianId: 32, relationship: "FATHER" });
    await waitFor(() => expect(calls(fetch, "GET", LIST).length).toBeGreaterThanOrEqual(2));
  });

  it("checks the add form before sending and puts server field problems on the fields", async () => {
    const fetch = routeFetch([
      ["GET", LIST, () => json(200, [])],
      ["POST", LIST, () => json(400, {
        code: "VALIDATION_FAILED", detail: "Please check the form.",
        errors: [{ field: "phone", code: "INVALID_VALUE", message: "Phone number is not valid." }],
      })],
    ]);
    renderWithProviders(<GuardiansPanel studentId="55" canEdit />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Add" }));
    let dialog = await screen.findByRole("dialog");
    await ui.click(within(dialog).getByRole("button", { name: "Save" }));
    expect(await within(dialog).findAllByText("Please fill this in.")).toHaveLength(2);

    await ui.click(within(dialog).getByRole("tab", { name: "Already registered" }));
    await ui.type(within(dialog).getByLabelText("Guardian ID"), "abc");
    await ui.click(within(dialog).getByRole("button", { name: "Save" }));
    expect(await within(dialog).findByText("This value is not valid.")).toBeInTheDocument();
    expect(calls(fetch, "POST")).toHaveLength(0);

    await ui.click(within(dialog).getByRole("tab", { name: "New person" }));
    await ui.type(within(dialog).getByLabelText("Name (Khmer)"), "ម៉ៅ ស្រីនាង");
    await ui.type(within(dialog).getByLabelText(/Phone/), "123456");
    await ui.click(within(dialog).getByRole("combobox", { name: "Relationship" }));
    await ui.click(await screen.findByRole("option", { name: "Mother" }));
    await ui.click(within(dialog).getByRole("button", { name: "Save" }));
    expect(await within(dialog).findByText("Phone number is not valid.")).toBeInTheDocument();
    expect(body(calls(fetch, "POST")[0])).toEqual({
      nameKh: "ម៉ៅ ស្រីនាង", phone: "123456", relationship: "MOTHER", isPrimary: false,
    });

    await ui.click(within(dialog).getByText("Cancel", { selector: "button" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    await ui.click(screen.getByRole("button", { name: "Add" }));
    dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByLabelText("Name (Khmer)")).toHaveValue("");
  });
});
