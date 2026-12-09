// req: S5-T09, FR-CLS-005, BR-007, API-CLS-09 — promotion screen: next year, guessed target classes, preview with
// the suggested results, a staff change, every student needs a result, confirm runs the job.
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders } from "@/test/render";
import type { ClassRow, Me, PromotionPreview } from "@/lib/types";
import { GRADES } from "./fixtures";
import { guessTarget, PromotionView } from "./promotion";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace: vi.fn(), push: vi.fn() }),
  usePathname: () => "/classes/promotion",
  useSearchParams: () => new URLSearchParams(),
}));

const DIRECTOR: Me = {
  id: "7", username: "d1", displayName: "Director", phone: null, email: null, preferredLanguage: "en",
  mustChangePassword: false, permissions: ["CLASS_MANAGE"],
  roles: [{ code: "SCHOOL_DIRECTOR", nameKh: "នាយក", nameEn: "Director", scopeType: "SCHOOL", scopeId: "9" }],
};
const YEAR = (id: string, start: string, end: string, current: boolean) => ({ id, name: `Y${id}`, startDate: start, endDate: end, current });
const cls = (id: string, name: string, gradeId: number): ClassRow => ({
  id, name, gradeId, trackId: null, shift: "MORNING", homeroomId: null, homeroomName: null, room: null, students: 2,
});
const THIS_YEAR = [cls("50", "7A", 7)];
const NEXT_YEAR = [cls("60", "8B", 8), cls("61", "8A", 8), cls("62", "7A", 7)];

type Body = { classes: { classId: string; promotedToClassId?: string; repeatToClassId?: string;
  changes: { enrollmentId: string; yearResult: string }[] }[] };
function preview(body: Body): PromotionPreview {
  const change = (id: string) => body.classes[0].changes.find((c) => c.enrollmentId === id)?.yearResult ?? null;
  const second = change("e2");
  return {
    academicYearId: "3", nextAcademicYearId: "4", passPercent: 50, missing: second ? 0 : 1,
    classes: [{
      classId: "50", className: "7A", gradeId: 7, promotedToClassId: body.classes[0].promotedToClassId ?? null,
      repeatToClassId: body.classes[0].repeatToClassId ?? null, promoted: 1, repeat: second === "REPEAT" ? 1 : 0,
      graduated: 0, missing: second ? 0 : 1,
      students: [
        { enrollmentId: "e1", studentId: "s1", studentCode: "C1", nameKh: "សុខ", average: 35, percent: 70,
          suggested: "PROMOTED", result: "PROMOTED", done: false },
        { enrollmentId: "e2", studentId: "s2", studentCode: "C2", nameKh: "ចាន់", average: null, percent: null,
          suggested: null, result: second as "REPEAT" | null, done: false },
      ],
    }],
  };
}

function stub(years = [YEAR("3", "2026-11-01", "2027-08-31", true), YEAR("4", "2027-11-01", "2028-08-31", false)]) {
  const fn = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = new URL(String(input), "http://x");
    const method = init?.method ?? "GET";
    const body = init?.body ? JSON.parse(String(init.body)) : undefined;
    if (url.pathname === "/api/v1/me") return json(200, DIRECTOR);
    if (url.pathname === "/api/v1/auth/csrf") return json(200, { token: "t" });
    if (url.pathname === "/api/v1/academic-years") return json(200, { items: years });
    if (url.pathname === "/api/v1/grades") return json(200, [...GRADES, { id: "8", levelId: "2", nameKh: "ថ្នាក់ទី៨", nameEn: "Grade 8" }]);
    if (url.pathname === "/api/v1/tracks") return json(200, []);
    if (url.pathname === "/api/v1/schools/9/classes") {
      const year = url.searchParams.get("academicYearId");
      return json(200, { academicYearId: year, items: year === "4" ? NEXT_YEAR : THIS_YEAR });
    }
    if (url.pathname === "/api/v1/schools/9/promotion" && method === "POST") {
      return url.searchParams.get("dryRun") === "true" ? json(200, preview(body)) : json(202, { jobId: "55" });
    }
    if (url.pathname === "/api/v1/jobs/55") {
      return json(200, { id: "55", type: "PROMOTION", status: "SUCCEEDED", progress: 100, progressMessage: null,
        result: { classes: 1, promoted: 1, repeat: 1, graduated: 0, alreadyDone: 0 }, resultFileId: null, error: null,
        createdAt: "2027-08-20T03:00:00Z", finishedAt: null });
    }
    throw new Error(`unexpected fetch ${method} ${url}`);
  });
  vi.stubGlobal("fetch", fn);
  return fn;
}
const previewBodies = (fetch: ReturnType<typeof stub>) => fetch.mock.calls
  .filter(([u]) => String(u).includes("/promotion?dryRun=true"))
  .map(([, i]) => JSON.parse(String((i as RequestInit).body)) as Body);

describe("guessTarget", () => {
  it("prefers the class with the same letter in the grade, else the first one", () => {
    expect(guessTarget("7A", 8, NEXT_YEAR)).toBe("61");
    expect(guessTarget("7C", 8, NEXT_YEAR)).toBe("60");
    expect(guessTarget("7A", 9, NEXT_YEAR)).toBeUndefined();
  });
});

describe("PromotionView", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("previews with the guessed classes, needs a result for everyone, then promotes", async () => {
    const fetch = stub();
    renderWithProviders(<PromotionView />);
    expect(await screen.findByRole("combobox", { name: "Next year's class for promoted students of 7A" }))
      .toHaveTextContent("8A");
    expect(screen.getByRole("combobox", { name: "Next year's class for repeaters of 7A" })).toHaveTextContent("7A");
    await userEvent.click(screen.getByRole("button", { name: "Preview" }));

    expect(await screen.findByTestId("promotion-missing")).toHaveTextContent("1 students have no year result");
    expect(previewBodies(fetch)[0]).toEqual({
      academicYearId: "3", nextAcademicYearId: "4",
      classes: [{ classId: "50", promotedToClassId: "61", repeatToClassId: "62", changes: [] }],
    });
    const rows = within(screen.getByRole("region", { name: "Preview" })).getAllByRole("row").slice(1);
    expect(rows[0]).toHaveTextContent("70.00");
    expect(rows[0]).toHaveTextContent("Promoted");
    expect(screen.getByRole("button", { name: "Promote" })).toBeDisabled();

    // the staff choose a result for the student without one: the preview is asked again with the change
    await userEvent.click(screen.getByRole("combobox", { name: "Result of ចាន់" }));
    expect(screen.queryByRole("option", { name: "Graduated" })).not.toBeInTheDocument();
    await userEvent.click(await screen.findByRole("option", { name: "Repeat" }));
    await waitFor(() => expect(screen.queryByTestId("promotion-missing")).not.toBeInTheDocument());
    expect(previewBodies(fetch).at(-1)?.classes[0].changes).toEqual([{ enrollmentId: "e2", yearResult: "REPEAT" }]);

    await userEvent.click(screen.getByRole("button", { name: "Promote" }));
    await userEvent.click(within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Promote" }));
    expect(await screen.findByTestId("promotion-done"))
      .toHaveTextContent("Done: 1 promoted, 1 repeat, 0 graduated (0 were already done).");
    const confirm = fetch.mock.calls.find(([u, i]) => String(u) === "/api/v1/schools/9/promotion"
      && (i as RequestInit).method === "POST");
    expect(JSON.parse(String((confirm?.[1] as RequestInit).body)).classes[0].changes)
      .toEqual([{ enrollmentId: "e2", yearResult: "REPEAT" }]);
  });

  // S5-T13 review M4: once next year is current, the year just before it can still be promoted
  it("offers the year just ended as well as the current one", async () => {
    const fetch = stub([YEAR("2", "2025-11-01", "2026-08-31", false), YEAR("3", "2026-11-01", "2027-08-31", true),
      YEAR("4", "2027-11-01", "2028-08-31", false)]);
    renderWithProviders(<PromotionView />);
    const ending = await screen.findByRole("combobox", { name: "School year that ends" });
    expect(ending).toHaveTextContent("From Y3");
    await userEvent.click(ending);
    await userEvent.click(await screen.findByRole("option", { name: "From Y2" }));
    // the next year follows the chosen one: Y3 (the current year) is now the year the students go to
    expect(await screen.findByRole("combobox", { name: "Next school year" })).toHaveTextContent("Y3");
    await waitFor(() => expect(fetch.mock.calls.some(([u]) => String(u).includes("academicYearId=2"))).toBe(true));
  });

  it("asks for the next school year first", async () => {
    stub([YEAR("3", "2026-11-01", "2027-08-31", true)]);
    renderWithProviders(<PromotionView />);
    expect(await screen.findByText(/Create the next school year/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Preview" })).not.toBeInTheDocument();
  });

  it("uses Khmer on Khmer screens", async () => {
    stub();
    renderWithProviders(<PromotionView />, "km");
    expect(await screen.findByRole("heading", { name: "ការឡើងថ្នាក់" })).toBeInTheDocument();
    await userEvent.click(await screen.findByRole("button", { name: "មើលជាមុន" }));
    expect(await screen.findByText("ស្នើពីលទ្ធផលប្រចាំឆ្នាំ៖ ឡើងថ្នាក់ចាប់ពី ៥០ %")).toBeInTheDocument();
  });
});
