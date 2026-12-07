// req: FR-CLS-006, API-CLS-10/11 (PUT replaces the list; unassigned subjects are left out)
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { SubjectTeacher } from "@/lib/types";
import { CLASS, reference } from "./fixtures";
import { TeachingAssignments } from "./teaching-assignments";

const ROWS: SubjectTeacher[] = [
  { subjectId: "1", subjectCode: "KHM", nameKh: "ភាសាខ្មែរ", nameEn: "Khmer", staffId: "31", staffName: "សុខ ដារា" },
  { subjectId: "2", subjectCode: "MAT", nameKh: "គណិតវិទ្យា", nameEn: "Mathematics", staffId: null, staffName: null },
  { subjectId: "3", subjectCode: "SCI", nameKh: "វិទ្យាសាស្ត្រ", nameEn: "Science", staffId: null, staffName: null },
];

describe("TeachingAssignments", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("saves the full list without unassigned subjects", async () => {
    const fetch = routeFetch([
      ...reference,
      ["GET", "/api/v1/classes/50/teaching-assignments", () => json(200, ROWS)],
      ["PUT", "/api/v1/classes/50/teaching-assignments", () => json(200, ROWS)],
    ]);
    renderWithProviders(<TeachingAssignments cls={CLASS} editable />);
    const ui = userEvent.setup();
    const save = await screen.findByRole("button", { name: "Save" });
    expect(save).toBeDisabled();

    await ui.click(screen.getByRole("combobox", { name: "Mathematics" }));
    await ui.click(await screen.findByRole("option", { name: "ចាន់ វិបុល (Chan Vibol)" }));
    await ui.click(save);

    await waitFor(() => expect(fetch.mock.calls.some(([, i]) => i?.method === "PUT")).toBe(true));
    const body = JSON.parse(String(fetch.mock.calls.find(([, i]) => i?.method === "PUT")![1]!.body));
    expect(body).toEqual({ items: [{ subjectId: 1, staffId: 31 }, { subjectId: 2, staffId: 32 }] });
  });

  it("is read-only without CLASS_MANAGE", async () => {
    routeFetch([...reference, ["GET", "/api/v1/classes/50/teaching-assignments", () => json(200, ROWS)]]);
    renderWithProviders(<TeachingAssignments cls={CLASS} editable={false} />);
    expect(await screen.findByText("សុខ ដារា")).toBeInTheDocument();
    expect(screen.getAllByText("Not assigned")).toHaveLength(2);
    expect(screen.queryByRole("combobox")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Save" })).not.toBeInTheDocument();
  });
});
