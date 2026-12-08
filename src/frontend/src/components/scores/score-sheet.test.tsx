// req: S4-T06, FR-SCO-001/002, BR-031..034, NFR-USE-03/05 — teacher score sheet: type scores, Absent toggle, row
// errors on their rows (local and from the server), complete x / y, whole-sheet save, locked read-only, version
// conflict, Khmer digits.
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { ScoreRow, ScoreSheet } from "@/lib/types";
import { ScoreSheetView } from "./score-sheet";

const row = (id: string, nameKh: string, nameLatin: string, score: number | null = null, isAbsent = false): ScoreRow =>
  ({ enrollmentId: id, studentId: `s${id}`, studentCode: `C${id}`, nameKh, nameLatin, gender: "F", score, isAbsent });

const SHEET: ScoreSheet = {
  classId: "50", className: "7A", gradeId: 7, periodId: "7", periodNameKh: "ខែធ្នូ", periodNameEn: "December test",
  subjectId: "3", subjectCode: "MATH", subjectNameKh: "គណិតវិទ្យា", subjectNameEn: "Mathematics", maxScore: 50,
  decimals: 2, locked: false, version: null, enteredAt: null, updatedAt: null, editable: true, notEditable: null,
  students: [row("1", "សុខ ដារា", "Sok Dara"), row("2", "ចាន់ វិបុល", "Chan Vibol"), row("3", "កែវ ស្រីនាង", "Keo Sreyneang")],
  entered: 0, absent: 0,
};

const PATH = "/api/v1/classes/50/scores";

function stub(sheet: ScoreSheet, onPut: (body: unknown) => Response = () => json(200, sheet)) {
  return routeFetch([
    ["GET", "/api/v1/auth/csrf", () => json(200, { token: "t" })],
    ["GET", PATH, () => json(200, sheet)],
    ["PUT", PATH, onPut],
  ]);
}

const puts = (fetch: ReturnType<typeof stub>) => fetch.mock.calls.filter((c) => (c[1] as RequestInit).method === "PUT");
const bodyOf = (call: unknown[]) => JSON.parse(String((call[1] as RequestInit).body));
const scoreOf = (name: string) => screen.getByRole("textbox", { name: `Score of ${name}` });

describe("ScoreSheetView", () => {
  it("types scores, marks an absent student and saves only the filled rows", async () => {
    const saved: ScoreSheet = {
      ...SHEET, version: 1, enteredAt: "2026-12-08T03:00:00Z", updatedAt: "2026-12-08T03:00:00Z", entered: 1, absent: 1,
      students: [row("1", "សុខ ដារា", "Sok Dara", 42.5), row("2", "ចាន់ វិបុល", "Chan Vibol", null, true),
        row("3", "កែវ ស្រីនាង", "Keo Sreyneang")],
    };
    const fetch = stub(SHEET, () => json(200, saved));
    const user = userEvent.setup();
    renderWithProviders(<ScoreSheetView classId="50" periodId="7" subjectId="3" />);

    expect(await screen.findByRole("heading", { name: "Mathematics" })).toBeInTheDocument();
    expect(screen.getByTestId("max-score")).toHaveTextContent("Out of 50");
    expect(screen.getByText("December test")).toBeInTheDocument();
    expect(screen.getByTestId("sheet-progress")).toHaveTextContent("Complete 0 / 3");
    expect(screen.getByRole("button", { name: "Saved — no changes" })).toBeDisabled();

    await user.type(scoreOf("សុខ ដារា (Sok Dara)"), "42.5");
    await user.click(screen.getByRole("button", { name: "ចាន់ វិបុល (Chan Vibol) was absent" }));
    expect(screen.getByRole("button", { name: "ចាន់ វិបុល (Chan Vibol) was absent" })).toHaveAttribute("aria-pressed", "true");
    expect(scoreOf("ចាន់ វិបុល (Chan Vibol)")).toBeDisabled();
    expect(screen.getByTestId("sheet-progress")).toHaveTextContent("Complete 2 / 3");

    await user.click(screen.getByRole("button", { name: "Save scores" }));
    expect(await screen.findByText("Scores saved.")).toBeInTheDocument();
    const [put] = puts(fetch);
    expect(String(put[0])).toBe(`${PATH}?assessmentPeriodId=7&subjectId=3`);
    expect(bodyOf(put)).toEqual({
      version: null,
      scores: [{ enrollmentId: "1", score: 42.5, isAbsent: false }, { enrollmentId: "2", score: null, isAbsent: true }],
    });
    expect(((put[1] as RequestInit).headers as Record<string, string>)["Idempotency-Key"]).toBeTruthy();
    // the saved sheet is shown: no changes left
    expect(await screen.findByRole("button", { name: "Saved — no changes" })).toBeDisabled();
    expect(scoreOf("សុខ ដារា (Sok Dara)")).toHaveValue("42.5");
  });

  it("shows a typing problem on its own row once the row is left, and blocks the save", async () => {
    const fetch = stub(SHEET);
    const user = userEvent.setup();
    renderWithProviders(<ScoreSheetView classId="50" periodId="7" subjectId="3" />);
    const first = await screen.findByRole("textbox", { name: "Score of សុខ ដារា (Sok Dara)" });

    await user.type(first, "51");
    expect(screen.queryByText("No more than 50.")).not.toBeInTheDocument();
    await user.keyboard("{Enter}"); // moves to the next student
    expect(scoreOf("ចាន់ វិបុល (Chan Vibol)")).toHaveFocus();
    expect(screen.getByText("No more than 50.")).toBeInTheDocument();
    expect(first).toHaveAttribute("aria-invalid", "true");

    await user.type(scoreOf("ចាន់ វិបុល (Chan Vibol)"), "7.125");
    await user.click(screen.getByRole("button", { name: "Save scores" }));
    expect(await screen.findByText("Fix the marked scores first.")).toBeInTheDocument();
    expect(screen.getByText("At most 2 decimals.")).toBeInTheDocument();
    expect(first).toHaveFocus();
    expect(puts(fetch)).toHaveLength(0);

    await user.clear(first);
    await user.type(first, "50");
    expect(screen.queryByText("No more than 50.")).not.toBeInTheDocument();
  });

  it("puts the server's row problems on the students' rows", async () => {
    const withScores = { ...SHEET, version: 1, students: [row("1", "សុខ ដារា", "Sok Dara"), row("2", "ចាន់ វិបុល", "Chan Vibol", 10),
      row("3", "កែវ ស្រីនាង", "Keo Sreyneang", 20)] };
    stub(withScores, () => json(422, {
      code: "SCORE_OUT_OF_RANGE", detail: "Some scores are wrong.",
      // row 1 of the request is the student "Keo Sreyneang" (row 0 is Chan Vibol; Sok Dara has no score)
      errors: [{ field: "scores[1].score", code: "MAX_EXCEEDED", message: "Score must not be more than 15." }],
    }));
    const user = userEvent.setup();
    renderWithProviders(<ScoreSheetView classId="50" periodId="7" subjectId="3" />);
    const third = await screen.findByRole("textbox", { name: "Score of កែវ ស្រីនាង (Keo Sreyneang)" });
    await user.clear(third);
    await user.type(third, "21");
    await user.click(screen.getByRole("button", { name: "Save changes" }));

    const item = third.closest("li") as HTMLElement;
    expect(await within(item).findByRole("alert")).toHaveTextContent("Score must not be more than 15.");
    expect(third).toHaveAttribute("aria-invalid", "true");
    // changing the row clears the server's message
    await user.type(third, "{Backspace}");
    expect(within(item).queryByRole("alert")).not.toBeInTheDocument();
  });

  it("is read-only with a banner when the test is locked", async () => {
    stub({ ...SHEET, locked: true, editable: false, notEditable: "PERIOD_LOCKED", version: 3,
      students: [row("1", "សុខ ដារា", "Sok Dara", 30), row("2", "ចាន់ វិបុល", "Chan Vibol", null, true)] });
    renderWithProviders(<ScoreSheetView classId="50" periodId="7" subjectId="3" />);
    expect(await screen.findByTestId("not-editable")).toHaveTextContent("The director has locked this test.");
    expect(scoreOf("សុខ ដារា (Sok Dara)")).toBeDisabled();
    expect(scoreOf("សុខ ដារា (Sok Dara)")).toHaveValue("30");
    expect(screen.getByRole("button", { name: "ចាន់ វិបុល (Chan Vibol) was absent" })).toBeDisabled();
    expect(screen.queryByRole("button", { name: /Save/ })).not.toBeInTheDocument();
    expect(screen.getByTestId("sheet-progress")).toHaveTextContent("Complete 2 / 2");
  });

  it("explains a subject the teacher does not teach", async () => {
    stub({ ...SHEET, editable: false, notEditable: "NOT_ASSIGNED_TO_SUBJECT" });
    renderWithProviders(<ScoreSheetView classId="50" periodId="7" subjectId="3" />);
    expect(await screen.findByTestId("not-editable")).toHaveTextContent("You do not teach this subject in this class");
  });

  it("reloads the sheet after someone else saved it first", async () => {
    let gets = 0;
    const newer = { ...SHEET, version: 2, updatedAt: "2026-12-08T04:00:00Z", students: [row("1", "សុខ ដារា", "Sok Dara", 33),
      row("2", "ចាន់ វិបុល", "Chan Vibol"), row("3", "កែវ ស្រីនាង", "Keo Sreyneang")] };
    routeFetch([
      ["GET", "/api/v1/auth/csrf", () => json(200, { token: "t" })],
      ["GET", PATH, () => json(200, gets++ === 0 ? SHEET : newer)],
      ["PUT", PATH, () => json(409, { code: "VERSION_CONFLICT", detail: "changed" })],
    ]);
    const user = userEvent.setup();
    renderWithProviders(<ScoreSheetView classId="50" periodId="7" subjectId="3" />);
    await user.type(await screen.findByRole("textbox", { name: "Score of សុខ ដារា (Sok Dara)" }), "12");
    await user.click(screen.getByRole("button", { name: "Save scores" }));
    expect(await screen.findByText(/Someone else saved these scores just now/)).toBeInTheDocument();
    await waitFor(() => expect(scoreOf("សុខ ដារា (Sok Dara)")).toHaveValue("33"));
  });

  it("shows Khmer digits in Khmer and accepts Khmer digits typed", async () => {
    const fetch = stub({ ...SHEET, version: 1, students: [row("1", "សុខ ដារា", "Sok Dara", 12.5), row("2", "ចាន់ វិបុល", "Chan Vibol")] });
    const user = userEvent.setup();
    renderWithProviders(<ScoreSheetView classId="50" periodId="7" subjectId="3" />, "km");
    expect(await screen.findByTestId("max-score")).toHaveTextContent("ពិន្ទុពេញ ៥០");
    expect(screen.getByRole("textbox", { name: "ពិន្ទុរបស់ សុខ ដារា" })).toHaveValue("១២.៥");
    expect(screen.getByTestId("sheet-progress")).toHaveTextContent("រួចរាល់ ១ / ២");
    await user.type(screen.getByRole("textbox", { name: "ពិន្ទុរបស់ ចាន់ វិបុល" }), "៧");
    await user.click(screen.getByRole("button", { name: "រក្សាទុកការកែប្រែ" }));
    await waitFor(() => expect(puts(fetch)).toHaveLength(1));
    expect(bodyOf(puts(fetch)[0]).scores).toEqual([
      { enrollmentId: "1", score: 12.5, isAbsent: false }, { enrollmentId: "2", score: 7, isAbsent: false },
    ]);
  });

  it("shows the server's message when the sheet cannot be opened", async () => {
    routeFetch([["GET", PATH, () => json(404, { code: "NOT_FOUND", detail: "Class not found." })]]);
    renderWithProviders(<ScoreSheetView classId="50" periodId="7" subjectId="3" />);
    expect(await screen.findByText("Class not found.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Try again" })).toBeInTheDocument();
  });
});
