// req: FR-CLS-004, BR-004 (leaving needs a date and a reason), API-CLS-07
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { DropOutDialog } from "./drop-out-dialog";
import { STUDENT } from "./fixtures";

describe("DropOutDialog", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("requires a reason, then sends status, date and reason with the version", async () => {
    const fetch = routeFetch([["PATCH", "/api/v1/enrollments/700", () => json(200, [])]]);
    const onClose = vi.fn();
    renderWithProviders(<DropOutDialog classId="50" student={STUDENT} onClose={onClose} />);
    const ui = userEvent.setup();
    await ui.click(screen.getByRole("button", { name: "Drop out" }));
    expect(await screen.findByText("Please fill this in.")).toBeInTheDocument();
    expect(fetch).not.toHaveBeenCalled();

    const date = screen.getByLabelText("Date left");
    await ui.clear(date);
    await ui.type(date, "2026-11-30");
    await ui.type(screen.getByLabelText("Reason"), "Moved to another province");
    await ui.click(screen.getByRole("button", { name: "Drop out" }));
    await waitFor(() => expect(onClose).toHaveBeenCalled());
    expect(JSON.parse(String(fetch.mock.calls[0][1]!.body))).toEqual({
      version: 1, status: "DROPPED_OUT", leftOn: "2026-11-30", leaveReason: "Moved to another province",
    });
  });

  it("shows LEAVE_REASON_REQUIRED from the server on the reason field", async () => {
    routeFetch([["PATCH", "/api/v1/enrollments/700", () =>
      json(400, { code: "LEAVE_REASON_REQUIRED", detail: "Please give the reason for leaving." })]]);
    renderWithProviders(<DropOutDialog classId="50" student={STUDENT} onClose={vi.fn()} />);
    const ui = userEvent.setup();
    await ui.type(screen.getByLabelText("Reason"), "  x");
    await ui.click(screen.getByRole("button", { name: "Drop out" }));
    expect(await screen.findByText("Please give the reason for leaving.")).toBeInTheDocument();
  });

  it("shows INVALID_DATE_RANGE on the date field", async () => {
    routeFetch([["PATCH", "/api/v1/enrollments/700", () =>
      json(400, { code: "INVALID_DATE_RANGE", detail: "The date is before the enrollment date." })]]);
    const onClose = vi.fn();
    renderWithProviders(<DropOutDialog classId="50" student={STUDENT} onClose={onClose} />);
    const ui = userEvent.setup();
    await ui.type(screen.getByLabelText("Reason"), "Family moved");
    await ui.click(screen.getByRole("button", { name: "Drop out" }));
    expect(await screen.findByText("The date is before the enrollment date.")).toBeInTheDocument();
    expect(screen.getByLabelText("Date left")).toHaveAttribute("aria-invalid", "true");
    expect(onClose).not.toHaveBeenCalled();
  });

  it("closes and reloads the roster when the enrollment changed meanwhile", async () => {
    routeFetch([["PATCH", "/api/v1/enrollments/700", () =>
      json(409, { code: "VERSION_CONFLICT", detail: "Someone else changed this enrollment." })]]);
    const onClose = vi.fn();
    renderWithProviders(<DropOutDialog classId="50" student={STUDENT} onClose={onClose} />);
    const ui = userEvent.setup();
    await ui.type(screen.getByLabelText("Reason"), "Family moved");
    await ui.click(screen.getByRole("button", { name: "Drop out" }));
    expect(await screen.findByText("Someone else changed this enrollment.")).toBeInTheDocument();
    expect(onClose).toHaveBeenCalled();
  });

  it("puts server field errors on the fields and keeps the dialog open for other errors", async () => {
    routeFetch([["PATCH", "/api/v1/enrollments/700", () => json(400, {
      code: "VALIDATION_FAILED", detail: "Please check the form.",
      errors: [{ field: "leaveReason", code: "SIZE", message: "The reason is too long." }],
    })]]);
    const onClose = vi.fn();
    renderWithProviders(<DropOutDialog classId="50" student={STUDENT} onClose={onClose} />);
    const ui = userEvent.setup();
    await ui.type(screen.getByLabelText("Reason"), "Family moved");
    await ui.click(screen.getByRole("button", { name: "Drop out" }));
    expect(await screen.findByText("The reason is too long.")).toBeInTheDocument();
    expect(onClose).not.toHaveBeenCalled();
  });

  it("closes on Cancel without calling the server", async () => {
    const fetch = routeFetch([]);
    const onClose = vi.fn();
    renderWithProviders(<DropOutDialog classId="50" student={STUDENT} onClose={onClose} />);
    await userEvent.setup().click(screen.getByRole("button", { name: "Cancel" }));
    expect(onClose).toHaveBeenCalled();
    expect(fetch).not.toHaveBeenCalled();
  });
});
