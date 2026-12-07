// req: BR-037 (bands cover 0–100 without gap / overlap), API-CUR-05/06 — mention bands tab and rule check
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import type { MentionBands } from "@/lib/types";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { ADMIN, SCHOOL_USER, YEARS } from "./fixtures";
import { bandProblem } from "./mention-bands";
import { MentionsTab } from "./mentions-tab";

const LEVELS = [
  { id: "2", code: "LOWER", nameKh: "អនុវិទ្យាល័យ", nameEn: "Lower secondary", firstGrade: 7, lastGrade: 9 },
  { id: "3", code: "UPPER", nameKh: "វិទ្យាល័យ", nameEn: "Upper secondary", firstGrade: 10, lastGrade: 12 },
];
const BANDS: MentionBands = {
  academicYearId: "2", levelId: 2,
  items: [
    { minPercent: 0, maxPercent: 50, mentionKh: "ធ្លាក់", mentionEn: "Fail", letterGrade: "F", passing: false },
    { minPercent: 50, maxPercent: 100, mentionKh: "ជាប់", mentionEn: "Pass", letterGrade: "P", passing: true },
  ],
};

const stub = (me = ADMIN, extra: Parameters<typeof routeFetch>[0] = []) => routeFetch([
  ["GET", "/api/v1/me", () => json(200, me)],
  ["GET", "/api/v1/academic-years", () => json(200, { items: YEARS })],
  ["GET", "/api/v1/education-levels", () => json(200, LEVELS)],
  ["GET", "/api/v1/mention-rules", () => json(200, BANDS)],
  ...extra,
]);

describe("bandProblem (BR-037)", () => {
  it("accepts bands that cover 0–100 end to end", () => {
    expect(bandProblem([{ min: 0, max: 50 }, { min: 50, max: 80 }, { min: 80, max: 100 }])).toBeNull();
  });

  it("finds each kind of problem", () => {
    expect(bandProblem([])).toEqual({ key: "bandsEmpty" });
    expect(bandProblem([{ min: 10, max: 100 }])).toEqual({ key: "bandsFirstMin" });
    expect(bandProblem([{ min: 0, max: 40 }, { min: 50, max: 100 }])).toEqual({ key: "bandsGap", band: 1 });
    expect(bandProblem([{ min: 0, max: 60 }, { min: 50, max: 100 }])).toEqual({ key: "bandsOverlap", band: 1 });
    expect(bandProblem([{ min: 0, max: 50 }, { min: 50, max: 90 }])).toEqual({ key: "bandsLastMax" });
    expect(bandProblem([{ min: 0, max: 50 }, { min: 50, max: 50 }])).toEqual({ key: "bandsOrder", band: 2 });
  });
});

describe("MentionsTab", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("loads the bands of the current year and the first level", async () => {
    const fetch = stub();
    renderWithProviders(<MentionsTab />);
    expect(await screen.findAllByTestId("band-row")).toHaveLength(2);
    expect(fetch.mock.calls.some(([u]) => u === "/api/v1/mention-rules?academicYearId=2&levelId=2")).toBe(true);
  });

  it("blocks saving when a gap appears and shows why", async () => {
    const fetch = stub();
    renderWithProviders(<MentionsTab />);
    const ui = userEvent.setup();
    const rows = await screen.findAllByTestId("band-row");
    const max = within(rows[0]).getByLabelText("To %");
    await ui.clear(max);
    await ui.type(max, "40");

    expect(await screen.findByText("There is a gap after band 1: its “To” must equal the next band's “From”."))
      .toBeInTheDocument();
    await ui.click(screen.getByRole("button", { name: "Save" }));
    expect(fetch.mock.calls.some(([, i]) => i?.method === "PUT")).toBe(false);
  });

  it("saves valid bands with the right body", async () => {
    const fetch = stub(ADMIN, [
      ["PUT", "/api/v1/mention-rules", () => json(200, BANDS)],
    ]);
    renderWithProviders(<MentionsTab />);
    const ui = userEvent.setup();
    const rows = await screen.findAllByTestId("band-row");
    // split "Pass" into 50–80 and a new 80–100 "Very good" band
    const max = within(rows[1]).getByLabelText("To %");
    await ui.clear(max);
    await ui.type(max, "៨០");
    expect(await screen.findByText("The last band must end at 100.")).toBeInTheDocument();
    await ui.click(screen.getByRole("button", { name: "Add band" }));
    const added = screen.getAllByTestId("band-row")[2];
    expect(within(added).getByLabelText("From %")).toHaveValue("៨០");
    await ui.type(within(added).getByLabelText("To %"), "100");
    await ui.type(within(added).getByLabelText("Mention (Khmer)"), "ល្អណាស់");
    await ui.type(within(added).getByLabelText("Mention (English)"), "Very good");
    await ui.type(within(added).getByLabelText("Letter"), "A");
    expect(screen.queryByTestId("bands-problem")).not.toBeInTheDocument();
    await ui.click(screen.getByRole("button", { name: "Save" }));

    await waitFor(() => expect(fetch.mock.calls.some(([, i]) => i?.method === "PUT")).toBe(true));
    const put = fetch.mock.calls.find(([, i]) => i?.method === "PUT")!;
    expect(put[0]).toBe("/api/v1/mention-rules?academicYearId=2&levelId=2");
    expect(JSON.parse(String(put[1]!.body))).toEqual({
      items: [
        { minPercent: 0, maxPercent: 50, mentionKh: "ធ្លាក់", mentionEn: "Fail", letterGrade: "F", isPassing: false },
        { minPercent: 50, maxPercent: 80, mentionKh: "ជាប់", mentionEn: "Pass", letterGrade: "P", isPassing: true },
        { minPercent: 80, maxPercent: 100, mentionKh: "ល្អណាស់", mentionEn: "Very good", letterGrade: "A", isPassing: true },
      ],
    });
  });

  it("shows the server's message when it rejects the bands", async () => {
    stub(ADMIN, [["PUT", "/api/v1/mention-rules", () =>
      json(400, { code: "MENTION_BANDS_INVALID", detail: "The bands must cover 0 to 100." })]]);
    renderWithProviders(<MentionsTab />);
    const ui = userEvent.setup();
    const rows = await screen.findAllByTestId("band-row");
    await ui.type(within(rows[1]).getByLabelText("Mention (English)"), "!");
    await ui.click(screen.getByRole("button", { name: "Save" }));
    expect(await within(await screen.findByTestId("bands-problem")).findByText("The bands must cover 0 to 100."))
      .toBeInTheDocument();
  });

  it("is a read-only table for a school role", async () => {
    stub(SCHOOL_USER);
    renderWithProviders(<MentionsTab />);
    expect(await screen.findByText("Pass")).toBeInTheDocument();
    expect(screen.queryByTestId("band-row")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Save" })).not.toBeInTheDocument();
  });
});
