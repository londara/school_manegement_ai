// req: FR-CLS-003, API-CLS-08 (move within the same grade; GRADE_MISMATCH)
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { CLASS, CLASS_LIST, STUDENT } from "./fixtures";
import { MoveDialog } from "./move-dialog";

async function chooseTarget(ui: ReturnType<typeof userEvent.setup>) {
  const select = await screen.findByRole("combobox", { name: "New class" });
  await waitFor(() => expect(select).toBeEnabled());
  await ui.click(select);
  return screen.findAllByRole("option");
}

describe("MoveDialog", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("offers only other classes of the same grade and posts the target", async () => {
    const fetch = routeFetch([
      ["GET", "/api/v1/schools/9/classes", () => json(200, CLASS_LIST)],
      ["POST", "/api/v1/enrollments/700/move", () => json(200, [STUDENT])],
    ]);
    const onClose = vi.fn();
    renderWithProviders(<MoveDialog cls={CLASS} student={STUDENT} onClose={onClose} />);
    const ui = userEvent.setup();
    const options = await chooseTarget(ui);
    expect(String(fetch.mock.calls[0][0])).toContain("academicYearId=3");
    expect(options.map((o) => o.textContent)).toEqual(["7B · 30 students"]);
    await ui.click(options[0]);
    await ui.click(screen.getByRole("button", { name: "Move to another class" }));
    await waitFor(() => expect(onClose).toHaveBeenCalled());
    const post = fetch.mock.calls.find(([, i]) => i?.method === "POST")!;
    expect(JSON.parse(String(post[1]!.body))).toEqual({ classId: 51 });
  });

  it("shows GRADE_MISMATCH from the server", async () => {
    routeFetch([
      ["GET", "/api/v1/schools/9/classes", () => json(200, CLASS_LIST)],
      ["POST", "/api/v1/enrollments/700/move", () =>
        json(409, { code: "GRADE_MISMATCH", detail: "The new class must be in the same grade." })],
    ]);
    const onClose = vi.fn();
    renderWithProviders(<MoveDialog cls={CLASS} student={STUDENT} onClose={onClose} />);
    const ui = userEvent.setup();
    await ui.click((await chooseTarget(ui))[0]);
    await ui.click(screen.getByRole("button", { name: "Move to another class" }));
    expect(await screen.findByText("The new class must be in the same grade.")).toBeInTheDocument();
    expect(onClose).not.toHaveBeenCalled();
  });

  it("reloads the roster when the enrollment is no longer active", async () => {
    routeFetch([
      ["GET", "/api/v1/schools/9/classes", () => json(200, CLASS_LIST)],
      ["POST", "/api/v1/enrollments/700/move", () =>
        json(409, { code: "ENROLLMENT_NOT_ACTIVE", detail: "This student has already left the class." })],
    ]);
    renderWithProviders(<MoveDialog cls={CLASS} student={STUDENT} onClose={vi.fn()} />);
    const ui = userEvent.setup();
    await ui.click((await chooseTarget(ui))[0]);
    await ui.click(screen.getByRole("button", { name: "Move to another class" }));
    expect(await screen.findByText("This student has already left the class.")).toBeInTheDocument();
  });

  it("says so when the grade has no other class", async () => {
    routeFetch([["GET", "/api/v1/schools/9/classes", () =>
      json(200, { academicYearId: "3", items: [CLASS_LIST.items[0]] })]]);
    renderWithProviders(<MoveDialog cls={CLASS} student={STUDENT} onClose={vi.fn()} />);
    expect(await screen.findByText("There is no other class of this grade.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Move to another class" })).toBeDisabled();
  });
});
