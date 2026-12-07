// req: FR-CLS-003 (repeater, move), FR-CLS-004 (drop-out), API-CLS-05/07/08 — roster row actions.
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { ClassStudents } from "./class-students";
import { CLASS, CLASS_LIST, STUDENT } from "./fixtures";

const REPEATER = { ...STUDENT, enrollmentId: "701", studentId: "101", nameKh: "សុខ មករា", nameLatin: null,
  gender: "M" as const, repeater: true, version: 4 };

const routes = (extra: Parameters<typeof routeFetch>[0] = []) => routeFetch([
  ["GET", "/api/v1/classes/50/students", () => json(200, [STUDENT, REPEATER])],
  ["GET", "/api/v1/schools/9/classes", () => json(200, CLASS_LIST)],
  ...extra,
]);

async function openMenu(ui: ReturnType<typeof userEvent.setup>, name: string) {
  await ui.click(await screen.findByRole("button", { name: `Actions for ${name}` }));
}

describe("ClassStudents", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("lists students with badges and no actions when read-only", async () => {
    routes();
    renderWithProviders(<ClassStudents cls={CLASS} editable={false} />);
    expect(await screen.findByText("កែវ ស្រីនាង")).toBeInTheDocument();
    expect(screen.getByText("Female")).toBeInTheDocument();
    expect(screen.getByText("Repeater")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Actions for/ })).not.toBeInTheDocument();
  });

  it("shows the empty roster", async () => {
    routeFetch([["GET", "/api/v1/classes/50/students", () => json(200, [])]]);
    renderWithProviders(<ClassStudents cls={CLASS} editable />);
    expect(await screen.findByText("No students in this class yet.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Enroll students" })).toBeInTheDocument();
  });

  it("shows a load error", async () => {
    routeFetch([["GET", "/api/v1/classes/50/students", () => json(403, { code: "FORBIDDEN", detail: "Not allowed." })]]);
    renderWithProviders(<ClassStudents cls={CLASS} editable />);
    expect(await screen.findByText("Not allowed.")).toBeInTheDocument();
  });

  it("toggles the repeater flag with the version", async () => {
    const fetch = routes([
      ["PATCH", "/api/v1/enrollments/700", () => json(200, [{ ...STUDENT, repeater: true, version: 2 }, REPEATER])],
      ["PATCH", "/api/v1/enrollments/701", () => json(200, [STUDENT, { ...REPEATER, repeater: false }])],
    ]);
    renderWithProviders(<ClassStudents cls={CLASS} editable />);
    const ui = userEvent.setup();
    await openMenu(ui, "កែវ ស្រីនាង");
    await ui.click(await screen.findByRole("menuitem", { name: "Mark as repeater" }));
    await openMenu(ui, "សុខ មករា");
    await ui.click(await screen.findByRole("menuitem", { name: "Not a repeater" }));
    await waitFor(() => expect(fetch.mock.calls.filter(([, i]) => i?.method === "PATCH")).toHaveLength(2));
    const bodies = fetch.mock.calls.filter(([, i]) => i?.method === "PATCH").map(([, i]) => JSON.parse(String(i!.body)));
    expect(bodies).toEqual([{ version: 1, isRepeater: true }, { version: 4, isRepeater: false }]);
  });

  it("shows a conflict when changing the repeater flag fails", async () => {
    routes([["PATCH", "/api/v1/enrollments/700", () =>
      json(409, { code: "VERSION_CONFLICT", detail: "Someone else changed this enrollment." })]]);
    renderWithProviders(<ClassStudents cls={CLASS} editable />);
    const ui = userEvent.setup();
    await openMenu(ui, "កែវ ស្រីនាង");
    await ui.click(await screen.findByRole("menuitem", { name: "Mark as repeater" }));
    expect(await screen.findByText("Someone else changed this enrollment.")).toBeInTheDocument();
  });

  it("opens the move and drop-out dialogs from the menu", async () => {
    routes();
    renderWithProviders(<ClassStudents cls={CLASS} editable />);
    const ui = userEvent.setup();
    await openMenu(ui, "កែវ ស្រីនាង");
    await ui.click(await screen.findByRole("menuitem", { name: "Move to another class" }));
    expect(await screen.findByRole("dialog", { name: "Move កែវ ស្រីនាង" })).toBeInTheDocument();
    await ui.click(screen.getByRole("button", { name: "Cancel" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());

    await openMenu(ui, "សុខ មករា");
    await ui.click(await screen.findByRole("menuitem", { name: "Drop out" }));
    expect(await screen.findByRole("dialog", { name: "សុខ មករា drops out" })).toBeInTheDocument();
  });
});
