// req: FR-STU-001/002/005, BR-003 (student ID unique: DUPLICATE_CODE), BR-009, API-STU-03/05 (error handling)
import { fireEvent, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { meWith, SCHOOL, STUDENT, studentRoutes } from "./test-fixtures";
import { StudentForm } from "./student-form";

const replace = vi.fn();
vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace, push: vi.fn(), back: vi.fn() }),
  useSearchParams: () => new URLSearchParams(),
  usePathname: () => "/students/new",
}));

async function fillRequired(ui: ReturnType<typeof userEvent.setup>) {
  await ui.type(await screen.findByLabelText("Name (Khmer)"), "សុខ ដារា");
  await ui.click(screen.getByRole("combobox", { name: "Gender" }));
  await ui.click(await screen.findByRole("option", { name: "Male" }));
  fireEvent.change(screen.getByLabelText("Date of birth"), { target: { value: "2014-06-01" } });
}

const sent = (fetch: ReturnType<typeof routeFetch>, method: string) =>
  JSON.parse(String(fetch.mock.calls.find(([, i]) => i?.method === method)![1]!.body));

describe("StudentForm errors and options", () => {
  beforeEach(() => {
    replace.mockReset();
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("checks required fields and a birth date in the future", async () => {
    const fetch = studentRoutes(["STUDENT_EDIT"]);
    renderWithProviders(<StudentForm schoolId="1" />);
    const ui = userEvent.setup();
    await screen.findByLabelText("Name (Khmer)");
    fireEvent.change(screen.getByLabelText("Date of birth"), { target: { value: "2999-01-01" } });
    await ui.click(screen.getByRole("button", { name: "Create" }));
    expect(await screen.findAllByText("Please fill this in.")).toHaveLength(2);
    expect(screen.getByText("This value is not valid.")).toBeInTheDocument();
    expect(fetch.mock.calls.some(([, i]) => i?.method === "POST")).toBe(false);
  });

  it("puts DUPLICATE_CODE on the student ID field", async () => {
    studentRoutes(["STUDENT_EDIT"], [
      ["POST", "/api/v1/students", () => json(409, { code: "DUPLICATE_CODE", detail: "This student ID is already used." })],
    ]);
    renderWithProviders(<StudentForm schoolId="1" />);
    const ui = userEvent.setup();
    await fillRequired(ui);
    await ui.type(screen.getByLabelText(/Student ID/), "2026-0001");
    await ui.click(screen.getByRole("button", { name: "Create" }));
    expect(await screen.findByText("This student ID is already used.")).toBeInTheDocument();
    expect(screen.getByLabelText(/Student ID/)).toHaveAttribute("aria-invalid", "true");
    expect(replace).not.toHaveBeenCalled();
  });

  it("puts server field problems on the fields", async () => {
    studentRoutes(["STUDENT_EDIT"], [
      ["POST", "/api/v1/students", () => json(400, {
        code: "VALIDATION_FAILED", detail: "Please check the form.",
        errors: [{ field: "village", code: "TOO_LONG", message: "Village name is too long." }],
      })],
    ]);
    renderWithProviders(<StudentForm schoolId="1" />);
    const ui = userEvent.setup();
    await fillRequired(ui);
    await ui.type(screen.getByLabelText(/Village/), "Phum 1");
    await ui.click(screen.getByRole("button", { name: "Create" }));
    expect(await screen.findByText("Village name is too long.")).toBeInTheDocument();
  });

  it("creates with commune and class S data when the user may see it", async () => {
    const fetch = studentRoutes(["STUDENT_EDIT", "STUDENT_SENSITIVE_VIEW"], [
      ["POST", "/api/v1/students", () => json(201, { ...STUDENT, id: "57" })],
    ]);
    renderWithProviders(<StudentForm schoolId="1" />);
    const ui = userEvent.setup();
    await fillRequired(ui);
    expect(await screen.findByTestId("sensitive-section")).toBeInTheDocument();
    await ui.click(screen.getByRole("combobox", { name: /Commune/ }));
    await ui.click(await screen.findByRole("option", { name: "Phsar Thmei" }));
    await ui.click(screen.getByRole("switch", { name: "Has a disability" }));
    await ui.type(screen.getByLabelText(/About the disability/), "Low vision");
    await ui.click(screen.getByRole("switch", { name: "ID Poor household" }));
    await ui.click(screen.getByRole("combobox", { name: /ID Poor level/ }));
    await ui.click(await screen.findByRole("option", { name: "Level 2" }));
    await ui.click(screen.getByRole("button", { name: "Create" }));

    await waitFor(() => expect(replace).toHaveBeenCalledWith("/students/57"));
    const body = sent(fetch, "POST");
    expect(body.communeId).toBe(1001);
    expect(body.sensitive).toEqual({ hasDisability: true, disabilityNote: "Low vision", isIdPoor: true, idPoorLevel: 2 });
  });

  it("shows VERSION_CONFLICT when someone else saved first", async () => {
    studentRoutes(["STUDENT_EDIT"], [
      ["PATCH", "/api/v1/students/55", () => json(409, { code: "VERSION_CONFLICT", detail: "Someone else changed this student." })],
    ]);
    renderWithProviders(<StudentForm student={STUDENT} />);
    const ui = userEvent.setup();
    await ui.type(await screen.findByLabelText(/Place of birth/), "Kandal");
    await ui.click(screen.getByRole("button", { name: "Save" }));
    expect(await screen.findByText("Someone else changed this student.")).toBeInTheDocument();
  });

  it("sends changed and cleared fields on edit", async () => {
    const fetch = studentRoutes(["STUDENT_EDIT"], [
      ["PATCH", "/api/v1/students/55", () => json(200, { ...STUDENT, version: 4 })],
    ]);
    renderWithProviders(<StudentForm student={{ ...STUDENT, temporary: false, studentCode: "2026-0100", village: "Phum 1" }} />);
    const ui = userEvent.setup();
    const name = await screen.findByLabelText("Name (Khmer)");
    await ui.clear(name);
    await ui.type(name, "សុខ ដារ៉ា");
    await ui.clear(screen.getByLabelText(/Village/));
    await ui.click(screen.getByRole("combobox", { name: "Gender" }));
    await ui.click(await screen.findByRole("option", { name: "Male" }));
    fireEvent.change(screen.getByLabelText("Date of birth"), { target: { value: "2015-04-02" } });
    await ui.click(screen.getByRole("button", { name: "Save" }));
    expect(await screen.findByText("Saved.")).toBeInTheDocument();
    expect(sent(fetch, "PATCH")).toEqual({
      version: 3, nameKh: "សុខ ដារ៉ា", village: "", gender: "M", dateOfBirth: "2015-04-02",
    });
    expect(screen.queryByText(/This is a temporary ID/)).not.toBeInTheDocument();
  });

  it("is read-only, shows the ID history and keeps a commune outside the district", async () => {
    studentRoutes(["STUDENT_VIEW"]);
    renderWithProviders(<StudentForm readOnly student={{
      ...STUDENT, temporary: false, studentCode: "2026-0100", communeId: "999",
      codeChanges: [{ oldCode: "TMP-2026-0001", newCode: "2026-0100", changedAt: "2026-11-20T03:00:00Z" }],
    }} />);
    expect(await screen.findByLabelText("Name (Khmer)")).toBeDisabled();
    expect(screen.queryByRole("button", { name: "Save" })).not.toBeInTheDocument();
    expect(screen.getByText("Student ID history")).toBeInTheDocument();
    expect(screen.getByText("TMP-2026-0001 → 2026-0100")).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole("combobox", { name: /Commune/ })).toHaveTextContent("#999"));
  });

  it("still works when the school cannot be loaded", async () => {
    routeFetch([
      ["GET", "/api/v1/me", () => json(200, meWith(["STUDENT_EDIT"]))],
      ["GET", "/api/v1/schools/1", () => json(403, { code: "FORBIDDEN", detail: "No." })],
      ["GET", "/api/v1/provinces", () => json(200, [{ id: SCHOOL.provinceId, parentId: null, code: "12", nameKh: "ភ្នំពេញ", nameEn: "Phnom Penh" }])],
    ]);
    renderWithProviders(<StudentForm schoolId="1" />);
    expect(await screen.findByLabelText("Name (Khmer)")).toBeEnabled();
    expect(screen.getByRole("combobox", { name: /District/ })).toBeDisabled();
  });
});
