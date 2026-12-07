// req: FR-ADM-007, EXT-003 (track for grades 10–12), BR-064 (copy), API-CUR-03/04/06 — curriculum tab
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import type { Curriculum } from "@/lib/types";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { CurriculumTab } from "./curriculum-tab";
import { ADMIN, SCHOOL_USER, YEARS } from "./fixtures";

const GRADES = [
  { id: "7", levelId: "2", nameKh: "ថ្នាក់ទី៧", nameEn: "Grade 7" },
  { id: "10", levelId: "3", nameKh: "ថ្នាក់ទី១០", nameEn: "Grade 10" },
];
const TRACKS = [
  { id: "1", code: "SCI", nameKh: "វិទ្យាសាស្ត្រ", nameEn: "Science" },
  { id: "2", code: "SOC", nameKh: "សង្គម", nameEn: "Social science" },
];
const SUBJECTS = [
  { id: "11", code: "MATH", nameKh: "គណិតវិទ្យា", nameEn: "Mathematics", active: true, version: 0 },
  { id: "12", code: "PHYS", nameKh: "រូបវិទ្យា", nameEn: "Physics", active: true, version: 0 },
  { id: "13", code: "OLD", nameKh: "ចាស់", nameEn: "Old subject", active: false, version: 0 },
];
const SAVED: Curriculum = {
  academicYearId: "2", gradeId: 10, trackId: "1",
  items: [{ subjectId: "11", subjectCode: "MATH", nameKh: "គណិតវិទ្យា", nameEn: "Mathematics", maxScore: 100,
    coefficient: 2, hoursPerWeek: 6, countedInAverage: true, sortOrder: 1 }],
};

const stub = (me = ADMIN, extra: Parameters<typeof routeFetch>[0] = []) => routeFetch([
  ["GET", "/api/v1/me", () => json(200, me)],
  ["GET", "/api/v1/academic-years", () => json(200, { items: YEARS })],
  ["GET", "/api/v1/grades", () => json(200, GRADES)],
  ["GET", "/api/v1/tracks", () => json(200, TRACKS)],
  ["GET", "/api/v1/subjects", () => json(200, { items: SUBJECTS })],
  ...extra,
]);

async function choose(ui: ReturnType<typeof userEvent.setup>, label: string, option: string) {
  await ui.click(screen.getByRole("combobox", { name: label }));
  await ui.click(await screen.findByRole("option", { name: option }));
}

describe("CurriculumTab", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("asks for a track only for grades 10–12 and loads with it", async () => {
    const fetch = stub(ADMIN, [
      ["GET", "/api/v1/curriculum-subjects", () => json(200, { ...SAVED, items: [] })],
    ]);
    renderWithProviders(<CurriculumTab />);
    const ui = userEvent.setup();
    await screen.findByText("Choose a grade to see its subjects.");

    await choose(ui, "Grade", "Grade 7");
    expect(screen.queryByRole("combobox", { name: "Track" })).not.toBeInTheDocument();
    await waitFor(() => expect(fetch.mock.calls.some(([u]) => String(u).includes("gradeId=7"))).toBe(true));
    expect(fetch.mock.calls.find(([u]) => String(u).includes("gradeId=7"))![0]).not.toContain("trackId");

    await choose(ui, "Grade", "Grade 10");
    expect(await screen.findByRole("combobox", { name: "Track" })).toBeInTheDocument();
    expect(screen.getByText("Grades 10–12 have tracks. Choose a track to see its subjects.")).toBeInTheDocument();
    await choose(ui, "Track", "Science");
    await waitFor(() => expect(fetch.mock.calls.some(([u]) =>
      u === "/api/v1/curriculum-subjects?academicYearId=2&gradeId=10&trackId=1")).toBe(true));
  });

  it("sends the edited rows with numbers as numbers", async () => {
    const fetch = stub(ADMIN, [
      ["GET", "/api/v1/curriculum-subjects", () => json(200, SAVED)],
      ["PUT", "/api/v1/curriculum-subjects", (b) => json(200, { ...SAVED, items: (b as Curriculum).items })],
    ]);
    renderWithProviders(<CurriculumTab />);
    const ui = userEvent.setup();
    await screen.findByText("Choose a grade to see its subjects.");
    await choose(ui, "Grade", "Grade 10");
    await choose(ui, "Track", "Science");
    expect(await screen.findAllByTestId("curriculum-row")).toHaveLength(1);

    await ui.click(screen.getByRole("button", { name: "Add subject" }));
    const rows = screen.getAllByTestId("curriculum-row");
    expect(within(rows[1]).queryByRole("option")).not.toBeInTheDocument();
    await ui.click(within(rows[1]).getByRole("combobox", { name: "Subject" }));
    // inactive subjects are not offered
    expect(screen.queryByRole("option", { name: /OLD/ })).not.toBeInTheDocument();
    await ui.click(await screen.findByRole("option", { name: "PHYS · Physics" }));
    await ui.type(within(rows[1]).getByLabelText("Max score"), "៥០");
    await ui.click(within(rows[1]).getByRole("checkbox", { name: "Counted in average" }));
    await ui.click(screen.getByRole("button", { name: "Save" }));

    await waitFor(() => expect(fetch.mock.calls.some(([, i]) => i?.method === "PUT")).toBe(true));
    const put = fetch.mock.calls.find(([, i]) => i?.method === "PUT")!;
    expect(put[0]).toBe("/api/v1/curriculum-subjects?academicYearId=2&gradeId=10&trackId=1");
    expect(JSON.parse(String(put[1]!.body))).toEqual({
      items: [
        { subjectId: 11, maxScore: 100, coefficient: 2, hoursPerWeek: 6, countedInAverage: true, sortOrder: 1 },
        { subjectId: 12, maxScore: 50, coefficient: 1, countedInAverage: false, sortOrder: 2 },
      ],
    });
    expect(await screen.findByText("Saved.")).toBeInTheDocument();
  });

  it("blocks a row without a subject and shows server field errors on the row", async () => {
    const fetch = stub(ADMIN, [
      ["GET", "/api/v1/curriculum-subjects", () => json(200, { ...SAVED, gradeId: 7, trackId: null })],
      ["PUT", "/api/v1/curriculum-subjects", () => json(400, {
        code: "VALIDATION_FAILED", detail: "Check the fields.",
        errors: [{ field: "items[0].maxScore", code: "INVALID", message: "Too high for this subject." }],
      })],
    ]);
    renderWithProviders(<CurriculumTab />);
    const ui = userEvent.setup();
    await screen.findByText("Choose a grade to see its subjects.");
    await choose(ui, "Grade", "Grade 7");
    await screen.findAllByTestId("curriculum-row");

    await ui.click(screen.getByRole("button", { name: "Add subject" }));
    await ui.click(screen.getByRole("button", { name: "Save" }));
    expect(await screen.findAllByText("Please fill this in.")).not.toHaveLength(0);
    expect(fetch.mock.calls.some(([, i]) => i?.method === "PUT")).toBe(false);

    await ui.click(screen.getByRole("button", { name: "Remove row 2" }));
    await ui.click(screen.getByRole("button", { name: "Save" }));
    expect(await screen.findByText("Too high for this subject.")).toBeInTheDocument();
  });

  it("copies rules to another year", async () => {
    const fetch = stub(ADMIN, [
      ["POST", "/api/v1/curriculum-subjects/copy", () => json(200, { curriculumRows: 40, mentionRows: 6 })],
    ]);
    renderWithProviders(<CurriculumTab />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Copy to another year" }));
    const dialog = await screen.findByRole("dialog");
    await ui.click(within(dialog).getByRole("combobox", { name: "To year" }));
    await ui.click(await screen.findByRole("option", { name: "2024-2025" }));
    await ui.click(within(dialog).getByRole("button", { name: "Copy" }));
    await waitFor(() => expect(fetch.mock.calls.some(([, i]) => i?.method === "POST")).toBe(true));
    const post = fetch.mock.calls.find(([, i]) => i?.method === "POST")!;
    expect(JSON.parse(String(post[1]!.body))).toEqual({ fromYearId: 2, toYearId: 1 });
    expect(await screen.findByText("Copied 40 curriculum rows and 6 mention bands.")).toBeInTheDocument();
  });

  it("is a read-only table for a school role", async () => {
    stub(SCHOOL_USER, [["GET", "/api/v1/curriculum-subjects", () => json(200, { ...SAVED, gradeId: 7, trackId: null })]]);
    renderWithProviders(<CurriculumTab />);
    const ui = userEvent.setup();
    await screen.findByText("Choose a grade to see its subjects.");
    await choose(ui, "Grade", "Grade 7");
    expect(await screen.findByText("Mathematics")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Save" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Add subject" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Copy to another year" })).not.toBeInTheDocument();
  });
});
