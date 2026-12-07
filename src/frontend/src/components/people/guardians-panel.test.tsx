// req: FR-STU-004, BR-005 (one main contact: PRIMARY_GUARDIAN_EXISTS), API-STU-06/07/08
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Guardian } from "@/lib/types";
import { GuardiansPanel } from "./guardians-panel";

const MOTHER: Guardian = {
  id: "31", nameKh: "ចាន់ សុភា", nameLatin: null, gender: "F", phone: "012 345 678", occupation: null,
  relationship: "MOTHER", primary: true, hasLogin: false, version: 1,
};
const FATHER: Guardian = { ...MOTHER, id: "32", nameKh: "សុខ វិចិត្រ", gender: "M", relationship: "FATHER", primary: false };

const bodies = (fetch: ReturnType<typeof routeFetch>, method: string) =>
  fetch.mock.calls.filter(([, i]) => i?.method === method).map(([, i]) => JSON.parse(String(i!.body)));

describe("GuardiansPanel", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("adds a new guardian and shows the updated list", async () => {
    const fetch = routeFetch([
      ["GET", "/api/v1/students/55/guardians", () => json(200, [MOTHER])],
      ["POST", "/api/v1/students/55/guardians", () => json(201, [MOTHER, FATHER])],
    ]);
    renderWithProviders(<GuardiansPanel studentId="55" canEdit />);
    expect(await screen.findByText("ចាន់ សុភា")).toBeInTheDocument();
    expect(screen.getByText("Main contact")).toBeInTheDocument();

    const ui = userEvent.setup();
    await ui.click(screen.getByRole("button", { name: "Add" }));
    const dialog = await screen.findByRole("dialog");
    await ui.type(within(dialog).getByLabelText("Name (Khmer)"), "សុខ វិចិត្រ");
    await ui.click(within(dialog).getByRole("combobox", { name: "Relationship" }));
    await ui.click(await screen.findByRole("option", { name: "Father" }));
    await ui.click(within(dialog).getByRole("button", { name: "Save" }));

    expect(await screen.findByText("សុខ វិចិត្រ")).toBeInTheDocument();
    expect(bodies(fetch, "POST")[0]).toEqual({ nameKh: "សុខ វិចិត្រ", relationship: "FATHER", isPrimary: false });
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
  });

  it("links an existing guardian as main contact and shows PRIMARY_GUARDIAN_EXISTS", async () => {
    const fetch = routeFetch([
      ["GET", "/api/v1/students/55/guardians", () => json(200, [MOTHER])],
      ["POST", "/api/v1/students/55/guardians", () =>
        json(409, { code: "PRIMARY_GUARDIAN_EXISTS", detail: "This student already has a main contact." })],
    ]);
    renderWithProviders(<GuardiansPanel studentId="55" canEdit />);
    await screen.findByText("ចាន់ សុភា");
    const ui = userEvent.setup();
    await ui.click(screen.getByRole("button", { name: "Add" }));
    const dialog = await screen.findByRole("dialog");
    await ui.click(within(dialog).getByRole("tab", { name: "Already registered" }));
    await ui.type(within(dialog).getByLabelText("Guardian ID"), "៤០");
    await ui.click(within(dialog).getByRole("combobox", { name: "Relationship" }));
    await ui.click(await screen.findByRole("option", { name: "Grandparent" }));
    await ui.click(within(dialog).getByRole("checkbox", { name: /Main contact/ }));
    await ui.click(within(dialog).getByRole("button", { name: "Save" }));

    expect(await within(dialog).findByText("This student already has a main contact.")).toBeInTheDocument();
    expect(bodies(fetch, "POST")[0]).toEqual({ guardianId: 40, relationship: "GRANDPARENT", isPrimary: true });
    expect(screen.getByRole("dialog")).toBeInTheDocument();
  });

  it("is read-only without STUDENT_EDIT", async () => {
    routeFetch([["GET", "/api/v1/students/55/guardians", () => json(200, [MOTHER, FATHER])]]);
    renderWithProviders(<GuardiansPanel studentId="55" canEdit={false} />);
    expect(await screen.findByText("សុខ វិចិត្រ")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Add" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Unlink" })).not.toBeInTheDocument();
  });
});
