// req: S7-T10 — FR-PAR-003 (student login), API-STU-10b (new temporary password on the student and guardian panels)
import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import { GuardiansPanel } from "@/components/people/guardians-panel";
import { STUDENT } from "@/components/people/test-fixtures";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Guardian } from "@/lib/types";
import { StudentLoginCard } from "./student-login";

const LOGIN = { userId: "88", username: "s2026-0001", temporaryPassword: "Kp7-wq2-Rt9" };

describe("Student login and new temporary passwords", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("creates a login for a student without one and shows the password once", async () => {
    const fetch = routeFetch([["POST", "/api/v1/students/55/account", () => json(201, LOGIN)]]);
    renderWithProviders(<StudentLoginCard student={STUDENT} canEdit />);
    expect(screen.getByText(/Only students in grades 10–12/)).toBeInTheDocument();
    await userEvent.setup().click(screen.getByRole("button", { name: "Create login" }));
    expect(await screen.findByTestId("temp-password")).toHaveTextContent("Kp7-wq2-Rt9");
    expect(fetch).toHaveBeenCalledWith("/api/v1/students/55/account", expect.objectContaining({ method: "POST" }));
  });

  it("gives a student with a login a new temporary password after confirmation", async () => {
    const fetch = routeFetch([["POST", "/api/v1/students/55/account/password-reset", () => json(200, LOGIN)]]);
    renderWithProviders(<StudentLoginCard student={{ ...STUDENT, hasLogin: true }} canEdit />);
    const ui = userEvent.setup();
    await ui.click(screen.getByRole("button", { name: "New temporary password" }));
    expect(fetch).not.toHaveBeenCalled();
    await ui.click(await screen.findByRole("button", { name: "Yes" }));
    expect(await screen.findByTestId("temp-password")).toHaveTextContent("Kp7-wq2-Rt9");
  });

  it("shows no buttons without STUDENT_EDIT", () => {
    renderWithProviders(<StudentLoginCard student={{ ...STUDENT, hasLogin: true }} canEdit={false} />);
    expect(screen.getByText("The student has a login.")).toBeInTheDocument();
    expect(screen.queryByRole("button")).not.toBeInTheDocument();
  });

  it("gives a guardian with a login a new temporary password", async () => {
    const mother: Guardian = {
      id: "32", nameKh: "ចាន់ ស្រីមុំ", nameLatin: null, gender: "F", phone: null, occupation: null,
      relationship: "MOTHER", primary: true, hasLogin: true, version: 1,
    };
    routeFetch([
      ["GET", "/api/v1/students/55/guardians", () => json(200, [mother])],
      ["POST", "/api/v1/guardians/32/account/password-reset", () => json(200, { ...LOGIN, username: "p32" })],
    ]);
    renderWithProviders(<GuardiansPanel studentId="55" canEdit />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "New temporary password" }));
    const confirm = await screen.findByRole("alertdialog");
    expect(within(confirm).getByRole("heading", { name: /Give ចាន់ ស្រីមុំ a new temporary password/ })).toBeInTheDocument();
    await ui.click(within(confirm).getByRole("button", { name: "Yes" }));
    expect(await screen.findByTestId("temp-password")).toHaveTextContent("Kp7-wq2-Rt9");
  });
});
