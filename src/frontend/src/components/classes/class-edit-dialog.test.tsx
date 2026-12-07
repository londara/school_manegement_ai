// req: FR-CLS-001/002, API-CLS-04 (PATCH changed fields + version, clearHomeroom, VERSION_CONFLICT)
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { ClassDetail } from "@/lib/types";
import { ClassEditDialog } from "./class-edit-dialog";
import { CLASS, reference } from "./fixtures";

const WITH_HOMEROOM: ClassDetail = { ...CLASS, homeroomId: "31", homeroomName: "សុខ ដារា", room: "12" };
const patchBody = (fetch: ReturnType<typeof routeFetch>) =>
  JSON.parse(String(fetch.mock.calls.find(([, i]) => i?.method === "PATCH")![1]!.body));

async function open(cls: ClassDetail) {
  const ui = userEvent.setup();
  renderWithProviders(<ClassEditDialog cls={cls} />);
  await ui.click(screen.getByRole("button", { name: "Edit" }));
  return ui;
}

describe("ClassEditDialog", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("sends only the changed fields with the version, and clearHomeroom for no homeroom", async () => {
    const fetch = routeFetch([...reference,
      ["PATCH", "/api/v1/classes/50", () => json(200, { ...WITH_HOMEROOM, version: 3 })]]);
    const ui = await open(WITH_HOMEROOM);
    const name = screen.getByLabelText("Class name");
    await ui.clear(name);
    await ui.type(name, "7C");
    await ui.clear(screen.getByLabelText("Room"));
    await ui.click(screen.getByRole("combobox", { name: "Homeroom teacher" }));
    await ui.click(await screen.findByRole("option", { name: "No homeroom teacher" }));
    await ui.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(fetch.mock.calls.some(([, i]) => i?.method === "PATCH")).toBe(true));
    expect(patchBody(fetch)).toEqual({ version: 2, name: "7C", room: "", clearHomeroom: true });
    expect(await screen.findByText("Saved.")).toBeInTheDocument();
  });

  it("sends a new homeroom teacher and shift", async () => {
    const fetch = routeFetch([...reference, ["PATCH", "/api/v1/classes/50", () => json(200, CLASS)]]);
    const ui = await open(CLASS);
    await ui.click(screen.getByRole("combobox", { name: "Shift" }));
    await ui.click(await screen.findByRole("option", { name: "Full day" }));
    await ui.click(screen.getByRole("combobox", { name: "Homeroom teacher" }));
    await ui.click(await screen.findByRole("option", { name: "ចាន់ វិបុល (Chan Vibol)" }));
    await ui.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(fetch.mock.calls.some(([, i]) => i?.method === "PATCH")).toBe(true));
    expect(patchBody(fetch)).toEqual({ version: 2, shift: "FULL_DAY", homeroomId: 32 });
  });

  it("does not call the server when nothing changed", async () => {
    const fetch = routeFetch([...reference]);
    const ui = await open(CLASS);
    await ui.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(fetch.mock.calls.some(([, i]) => i?.method === "PATCH")).toBe(false);
  });

  it("shows the conflict message when someone else saved first", async () => {
    routeFetch([...reference, ["PATCH", "/api/v1/classes/50", () =>
      json(409, { code: "VERSION_CONFLICT", detail: "Someone else changed this class." })]]);
    const ui = await open(CLASS);
    await ui.type(screen.getByLabelText("Room"), "5");
    await ui.click(screen.getByRole("button", { name: "Save" }));
    expect(await screen.findByText("Someone else changed this class.")).toBeInTheDocument();
  });

  it("puts CLASS_NAME_TAKEN on the name and TEACHER_NOT_IN_SCHOOL on the homeroom", async () => {
    let code = "CLASS_NAME_TAKEN";
    routeFetch([...reference, ["PATCH", "/api/v1/classes/50", () => json(409, { code, detail: `msg ${code}` })]]);
    const ui = await open(CLASS);
    await ui.type(screen.getByLabelText("Class name"), "x");
    await ui.click(screen.getByRole("button", { name: "Save" }));
    expect(await screen.findByText("msg CLASS_NAME_TAKEN")).toBeInTheDocument();
    code = "TEACHER_NOT_IN_SCHOOL";
    await ui.click(screen.getByRole("button", { name: "Save" }));
    expect(await screen.findByText("msg TEACHER_NOT_IN_SCHOOL")).toBeInTheDocument();
  });
});
