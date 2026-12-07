// req: FR-CLS-003, BR-002 (one class per student and year), API-CLS-06 (ALREADY_ENROLLED)
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { EnrollDialog } from "./enroll-dialog";
import { CLASS, STUDENT } from "./fixtures";

const row = (id: string, nameKh: string, classId: string | null = null, className: string | null = null) => ({
  id, studentCode: `S${id}`, temporary: false, nameKh, nameLatin: null, gender: "M", dateOfBirth: "2013-01-01",
  classId, className, gradeId: classId ? 7 : null,
});
const SEARCH = {
  items: [row("101", "សិស្ស ក"), row("102", "សិស្ស ខ"), row("103", "សិស្ស គ", "51", "7B")],
  page: { limit: 50, nextCursor: null, hasMore: false },
};

async function open() {
  const ui = userEvent.setup();
  renderWithProviders(<EnrollDialog cls={CLASS} />);
  await ui.click(screen.getByRole("button", { name: "Enroll students" }));
  await screen.findByRole("checkbox", { name: "សិស្ស ក" });
  return ui;
}

describe("EnrollDialog", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("lets only students without a class be chosen and posts their IDs", async () => {
    const fetch = routeFetch([
      ["GET", "/api/v1/schools/9/students", () => json(200, SEARCH)],
      ["POST", "/api/v1/classes/50/enrollments", () => json(201, [STUDENT])],
    ]);
    const ui = await open();
    const list = screen.getByRole("list", { name: "Students" });
    expect(within(list).getByRole("checkbox", { name: "សិស្ស គ" })).toBeDisabled();
    expect(within(list).getByText("In 7B")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Enroll" })).toBeDisabled();

    await ui.click(screen.getByRole("checkbox", { name: "សិស្ស ក" }));
    await ui.click(screen.getByRole("checkbox", { name: "សិស្ស ខ" }));
    expect(screen.getByText("2 selected")).toBeInTheDocument();
    await ui.click(screen.getByRole("button", { name: "Enroll" }));

    await waitFor(() => expect(fetch.mock.calls.some(([, i]) => i?.method === "POST")).toBe(true));
    const body = JSON.parse(String(fetch.mock.calls.find(([, i]) => i?.method === "POST")![1]!.body));
    expect(body.studentIds).toEqual([101, 102]);
    expect(body.enrolledOn).toMatch(/^\d{4}-\d{2}-\d{2}$/);
    expect(await screen.findByText("Students enrolled.")).toBeInTheDocument();
  });

  it("shows the ALREADY_ENROLLED message", async () => {
    routeFetch([
      ["GET", "/api/v1/schools/9/students", () => json(200, SEARCH)],
      ["POST", "/api/v1/classes/50/enrollments", () =>
        json(409, { code: "ALREADY_ENROLLED", detail: "សិស្ស ក is already in class 7C this year." })],
    ]);
    const ui = await open();
    await ui.click(screen.getByRole("checkbox", { name: "សិស្ស ក" }));
    await ui.click(screen.getByRole("button", { name: "Enroll" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("សិស្ស ក is already in class 7C this year.");
  });
});
