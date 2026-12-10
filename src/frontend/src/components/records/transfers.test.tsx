// req: S7-T10 — FR-TRF-001..004, API-TRF-01..04 (request, lists, summary, accept / reject / cancel), BR-013
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import { STUDENT } from "@/components/people/test-fixtures";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { TransferRow } from "@/lib/types";
import { TransferOutButton } from "./transfer-out";
import { TransfersList } from "./transfers-list";

const ROW: TransferRow = {
  id: "21", status: "REQUESTED", transferType: "MID_YEAR", reason: "Family moved", transferLetterNo: "12/25",
  rejectReason: null, requestedAt: "2026-11-20T03:00:00Z", decidedAt: null, version: 0, studentId: "55",
  studentCode: "2026-0001", nameKh: "សុខ ដារា", nameLatin: "Sok Dara", gender: "F", dateOfBirth: "2014-02-03",
  gradeId: 7, fromSchoolId: "2", fromSchoolName: "School B", toSchoolId: "1", toSchoolName: "School A",
};
const page = (items: TransferRow[]) => ({ items, page: { limit: 25, nextCursor: null, hasMore: false } });
const body = (fetch: ReturnType<typeof routeFetch>, method: string, url: string) =>
  JSON.parse(String(fetch.mock.calls.find(([u, i]) => u === url && i?.method === method)![1]!.body));
const query = (fetch: ReturnType<typeof routeFetch>) =>
  new URL(String(fetch.mock.calls.filter(([u]) => String(u).includes("/transfers?")).at(-1)![0]), "http://x").searchParams;

describe("TransfersList", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("shows a summary only, then accepts the student into a class", async () => {
    const fetch = routeFetch([
      ["GET", "/api/v1/schools/1/transfers", () => json(200, page([ROW]))],
      ["GET", "/api/v1/transfers/21", () => json(200, { transfer: ROW, history: [
        { academicYear: "2024-2025", gradeId: 6, schoolName: "School C", result: "PROMOTED", status: "COMPLETED", repeater: false },
      ] })],
      ["GET", "/api/v1/schools/1/classes", () => json(200, { academicYearId: "3", items: [
        { id: "70", name: "7A", gradeId: 7, trackId: null, shift: "MORNING", homeroomId: null, homeroomName: null, room: null, students: 30 },
      ] })],
      ["POST", "/api/v1/transfers/21/accept", () => json(200, { ...ROW, status: "ACCEPTED" })],
    ]);
    renderWithProviders(<TransfersList schoolId="1" canEdit />);
    expect(await screen.findByText("សុខ ដារា")).toBeInTheDocument();
    expect(screen.getByText("From: School B")).toBeInTheDocument();
    expect(query(fetch).get("direction")).toBe("incoming");
    expect(query(fetch).get("status")).toBe("REQUESTED");

    const ui = userEvent.setup();
    await ui.click(screen.getByRole("button", { name: "Open" }));
    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText(/You see a summary only/)).toBeInTheDocument();
    expect(await within(dialog).findByText("School C")).toBeInTheDocument();
    await ui.click(within(dialog).getByRole("button", { name: "Accept" }));
    await ui.click(within(dialog).getByRole("button", { name: "Accept" }));
    expect(await within(dialog).findByText("Please fill this in.")).toBeInTheDocument();
    await ui.click(within(dialog).getByRole("combobox", { name: "Class" }));
    await ui.click(await screen.findByRole("option", { name: /7A/ }));
    await ui.click(within(dialog).getByRole("checkbox", { name: "Repeats the grade" }));
    await ui.click(within(dialog).getByRole("button", { name: "Accept" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(body(fetch, "POST", "/api/v1/transfers/21/accept")).toMatchObject({ version: 0, classId: 70, repeater: true });
    expect(await screen.findByText("Accepted. សុខ ដារា is now in 7A.")).toBeInTheDocument();
  });

  it("rejects with a reason and shows a transfer that was decided meanwhile", async () => {
    const fetch = routeFetch([
      ["GET", "/api/v1/schools/1/transfers", () => json(200, page([ROW]))],
      ["GET", "/api/v1/transfers/21", () => json(200, { transfer: ROW, history: [] })],
      ["GET", "/api/v1/schools/1/classes", () => json(200, { academicYearId: "3", items: [] })],
      ["POST", "/api/v1/transfers/21/reject", () =>
        json(409, { code: "TRANSFER_NOT_PENDING", detail: "This transfer was already decided." })],
    ]);
    renderWithProviders(<TransfersList schoolId="1" canEdit />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Open" }));
    const dialog = await screen.findByRole("dialog");
    await ui.click(within(dialog).getByRole("button", { name: "Reject" }));
    await ui.type(within(dialog).getByLabelText("Why is the transfer rejected?"), " No place in grade 7 ");
    await ui.click(within(dialog).getByRole("button", { name: "Reject" }));
    expect(await within(dialog).findByText("This transfer was already decided.")).toBeInTheDocument();
    expect(body(fetch, "POST", "/api/v1/transfers/21/reject")).toEqual({ version: 0, reason: "No place in grade 7" });
  });

  it("cancels an outgoing transfer after confirmation and searches by Khmer-digit code", async () => {
    const fetch = routeFetch([
      ["GET", "/api/v1/schools/1/transfers", () => json(200, page([{ ...ROW, toSchoolName: null, transferType: "MID_YEAR" }]))],
      ["POST", "/api/v1/transfers/21/cancel", () => json(200, { ...ROW, status: "CANCELLED" })],
    ]);
    renderWithProviders(<TransfersList schoolId="1" canEdit />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("tab", { name: "Outgoing" }));
    expect(await screen.findByText("To: Outside the system")).toBeInTheDocument();
    await ui.click(screen.getByRole("button", { name: "Cancel transfer" }));
    await ui.click(await screen.findByRole("button", { name: "Yes" }));
    await waitFor(() => expect(body(fetch, "POST", "/api/v1/transfers/21/cancel")).toEqual({ version: 0 }));
    await ui.type(screen.getByLabelText("Find by student ID"), "២០២៦");
    await waitFor(() => expect(query(fetch).get("studentCode")).toBe("2026"));
    expect(query(fetch).get("direction")).toBe("outgoing");
  });

  it("without STUDENT_EDIT: no accept, reject or cancel", async () => {
    routeFetch([
      ["GET", "/api/v1/schools/1/transfers", () => json(200, page([ROW]))],
      ["GET", "/api/v1/transfers/21", () => json(200, { transfer: ROW, history: [] })],
      ["GET", "/api/v1/schools/1/classes", () => json(200, { academicYearId: "3", items: [] })],
    ]);
    renderWithProviders(<TransfersList schoolId="1" canEdit={false} />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Open" }));
    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).queryByRole("button", { name: "Accept" })).not.toBeInTheDocument();
    expect(within(dialog).queryByRole("button", { name: "Reject" })).not.toBeInTheDocument();
    expect(within(dialog).getAllByRole("button", { name: "Close" }).length).toBeGreaterThan(0);
    expect(within(dialog).getByText("03/02/2014")).toBeInTheDocument();
  });

  // req: S7-T14 security review SEC-01 (rest) — the server leaves out the date of birth of a rejected transfer
  it("shows no date of birth line when the server sends none", async () => {
    const rejected: TransferRow = { ...ROW, status: "REJECTED", rejectReason: "Full", dateOfBirth: null, version: 1 };
    routeFetch([
      ["GET", "/api/v1/schools/1/transfers", () => json(200, page([rejected]))],
      ["GET", "/api/v1/transfers/21", () => json(200, { transfer: rejected, history: [] })],
      ["GET", "/api/v1/schools/1/classes", () => json(200, { academicYearId: "3", items: [] })],
    ]);
    renderWithProviders(<TransfersList schoolId="1" canEdit={false} />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Open" }));
    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText("Sok Dara")).toBeInTheDocument();
    expect(within(dialog).queryByText(/2014/)).not.toBeInTheDocument();
  });
});

describe("TransferOutButton", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("needs a school for a transfer within the system and sends the chosen one", async () => {
    const fetch = routeFetch([
      ["GET", "/api/v1/transfers/schools", () => json(200, [
        { id: "1", nameKh: "សាលា ក", nameEn: "School A", emisCode: "1", districtName: "D", provinceName: "P" },
        { id: "2", nameKh: "សាលា ខ", nameEn: "School B", emisCode: "120102", districtName: "Daun Penh", provinceName: "Phnom Penh" },
      ])],
      ["POST", "/api/v1/transfers", () => json(201, ROW)],
    ]);
    renderWithProviders(<TransferOutButton student={STUDENT} />);
    const ui = userEvent.setup();
    await ui.click(screen.getByRole("button", { name: "Transfer out" }));
    const dialog = await screen.findByRole("dialog");
    await ui.type(within(dialog).getByLabelText("Reason"), "Family moved");
    await ui.click(within(dialog).getByRole("button", { name: "Transfer out" }));
    expect(await within(dialog).findByText("Please fill this in.")).toBeInTheDocument();
    await ui.type(within(dialog).getByLabelText("To school"), "Sch");
    // the student's own school is not offered
    await ui.click(await within(dialog).findByRole("button", { name: /School B/ }));
    expect(within(dialog).queryByRole("button", { name: /School A/ })).not.toBeInTheDocument();
    await ui.type(within(dialog).getByLabelText(/Transfer letter number/), "12/25");
    await ui.click(within(dialog).getByRole("button", { name: "Transfer out" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(body(fetch, "POST", "/api/v1/transfers")).toMatchObject({
      studentId: 55, transferType: "MID_YEAR", toSchoolId: 2, reason: "Family moved", transferLetterNo: "12/25",
    });
    expect(await screen.findByText(/Transfer requested/)).toBeInTheDocument();
  });

  it("sends no school for a school outside the system", async () => {
    const fetch = routeFetch([["POST", "/api/v1/transfers", () => json(201, { ...ROW, status: "ACCEPTED", toSchoolId: null })]]);
    renderWithProviders(<TransferOutButton student={STUDENT} />);
    const ui = userEvent.setup();
    await ui.click(screen.getByRole("button", { name: "Transfer out" }));
    const dialog = await screen.findByRole("dialog");
    await ui.click(within(dialog).getByRole("combobox", { name: "Type" }));
    await ui.click(await screen.findByRole("option", { name: "To a school outside the system" }));
    expect(within(dialog).queryByLabelText("To school")).not.toBeInTheDocument();
    await ui.type(within(dialog).getByLabelText("Reason"), "Moved to Thailand");
    await ui.click(within(dialog).getByRole("button", { name: "Transfer out" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    const sent = body(fetch, "POST", "/api/v1/transfers");
    expect(sent.transferType).toBe("TO_OUTSIDE");
    expect(sent).not.toHaveProperty("toSchoolId");
    expect(await screen.findByText("The student left for a school outside the system.")).toBeInTheDocument();
  });
});
