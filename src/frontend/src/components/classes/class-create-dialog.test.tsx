// req: FR-CLS-001, EXT-003 (track only for grades 10–12), API-CLS-02 (CLASS_NAME_TAKEN)
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { ClassCreateDialog } from "./class-create-dialog";
import { CLASS, reference } from "./fixtures";

async function open() {
  const ui = userEvent.setup();
  renderWithProviders(<ClassCreateDialog schoolId="9" academicYearId="3" />);
  await ui.click(screen.getByRole("button", { name: "New class" }));
  return ui;
}

async function chooseGrade(ui: ReturnType<typeof userEvent.setup>, name: string) {
  await ui.click(screen.getByRole("combobox", { name: "Grade" }));
  await ui.click(await screen.findByRole("option", { name }));
}

describe("ClassCreateDialog", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("asks for a track only for grades 10–12 and sends it", async () => {
    const fetch = routeFetch([...reference, ["POST", "/api/v1/schools/9/classes", () => json(201, CLASS)]]);
    const ui = await open();
    await chooseGrade(ui, "Grade 7");
    expect(screen.queryByRole("combobox", { name: "Track" })).not.toBeInTheDocument();

    await chooseGrade(ui, "Grade 10");
    const track = await screen.findByRole("combobox", { name: "Track" });
    await ui.type(screen.getByLabelText("Class name"), "10A");
    await ui.click(screen.getByRole("button", { name: "Create" }));
    expect(await screen.findByText("Please fill this in.")).toBeInTheDocument();
    expect(fetch.mock.calls.some(([, i]) => i?.method === "POST")).toBe(false);

    await ui.click(track);
    await ui.click(await screen.findByRole("option", { name: "Science" }));
    await ui.click(screen.getByRole("button", { name: "Create" }));
    await waitFor(() => expect(fetch.mock.calls.some(([, i]) => i?.method === "POST")).toBe(true));
    const post = fetch.mock.calls.find(([, i]) => i?.method === "POST")!;
    expect(JSON.parse(String(post[1]!.body))).toEqual({
      academicYearId: 3, gradeId: 10, trackId: 1, name: "10A", shift: "MORNING",
    });
  });

  it("does not send a track for lower grades", async () => {
    const fetch = routeFetch([...reference, ["POST", "/api/v1/schools/9/classes", () => json(201, CLASS)]]);
    const ui = await open();
    await chooseGrade(ui, "Grade 7");
    await ui.type(screen.getByLabelText("Class name"), "7A");
    await ui.click(screen.getByRole("button", { name: "Create" }));
    await waitFor(() => expect(fetch.mock.calls.some(([, i]) => i?.method === "POST")).toBe(true));
    const body = JSON.parse(String(fetch.mock.calls.find(([, i]) => i?.method === "POST")![1]!.body));
    expect(body.trackId).toBeUndefined();
    expect(body.gradeId).toBe(7);
  });

  it("sends homeroom and room, and shows TEACHER_NOT_IN_SCHOOL on the homeroom field", async () => {
    const fetch = routeFetch([...reference, ["POST", "/api/v1/schools/9/classes", () =>
      json(409, { code: "TEACHER_NOT_IN_SCHOOL", detail: "Sok Dara does not work at this school." })]]);
    const ui = await open();
    await chooseGrade(ui, "Grade 7");
    await ui.type(screen.getByLabelText("Class name"), "7A");
    await ui.type(screen.getByLabelText(/Room/), "១២");
    await ui.click(screen.getByRole("combobox", { name: /Homeroom teacher/ }));
    await ui.click(await screen.findByRole("option", { name: "សុខ ដារា (Sok Dara)" }));
    await ui.click(screen.getByRole("button", { name: "Create" }));
    expect(await screen.findByText("Sok Dara does not work at this school.")).toBeInTheDocument();
    const body = JSON.parse(String(fetch.mock.calls.find(([, i]) => i?.method === "POST")![1]!.body));
    expect(body).toMatchObject({ homeroomId: 31, room: "12" });
  });

  it("shows other server errors as a toast and closes on Cancel", async () => {
    routeFetch([...reference, ["POST", "/api/v1/schools/9/classes", () =>
      json(400, { code: "VALIDATION_FAILED", detail: "This school does not teach grade 7.",
        errors: [{ field: "gradeId", code: "GRADE", message: "This school does not teach grade 7." }] })]]);
    const ui = await open();
    await chooseGrade(ui, "Grade 7");
    await ui.type(screen.getByLabelText("Class name"), "7A");
    await ui.click(screen.getByRole("button", { name: "Create" }));
    expect(await screen.findByText("This school does not teach grade 7.")).toBeInTheDocument();
    await ui.click(screen.getByRole("button", { name: "Cancel" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
  });

  it("shows CLASS_NAME_TAKEN on the name field", async () => {
    routeFetch([...reference, ["POST", "/api/v1/schools/9/classes", () =>
      json(409, { code: "CLASS_NAME_TAKEN", detail: "There is already a class named 7A in this year." })]]);
    const ui = await open();
    await chooseGrade(ui, "Grade 7");
    await ui.type(screen.getByLabelText("Class name"), "7A");
    await ui.click(screen.getByRole("button", { name: "Create" }));
    expect(await screen.findByText("There is already a class named 7A in this year.")).toBeInTheDocument();
    expect(screen.getByLabelText("Class name")).toHaveAttribute("aria-invalid", "true");
  });
});
