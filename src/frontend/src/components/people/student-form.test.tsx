// req: FR-STU-001, BR-001 (possible duplicate → "Create anyway"), FR-STU-005 / BR-009 (class S fields only
//      with permission), API-STU-03/05
import { fireEvent, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders } from "@/test/render";
import { STUDENT, studentRoutes } from "./test-fixtures";
import { StudentForm } from "./student-form";

const replace = vi.fn();
vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace, push: vi.fn(), back: vi.fn() }),
  useSearchParams: () => new URLSearchParams(),
  usePathname: () => "/students/new",
}));

const posts = (fetch: ReturnType<typeof studentRoutes>) =>
  fetch.mock.calls.filter(([u, i]) => u === "/api/v1/students" && i?.method === "POST")
    .map(([, i]) => JSON.parse(String(i!.body)));

describe("StudentForm", () => {
  beforeEach(() => {
    replace.mockReset();
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("asks before creating a possible duplicate, then resends with confirmDuplicate", async () => {
    let calls = 0;
    const fetch = studentRoutes(["STUDENT_EDIT"], [
      ["POST", "/api/v1/students", () => (++calls === 1
        ? json(409, { code: "POSSIBLE_DUPLICATE_STUDENT", detail: "A student with this name and birth date exists: 2026-0042." })
        : json(201, { ...STUDENT, id: "56" }))],
    ]);
    renderWithProviders(<StudentForm schoolId="1" />);
    const ui = userEvent.setup();
    await ui.type(await screen.findByLabelText("Name (Khmer)"), "សុខ ដារា");
    await ui.click(screen.getByRole("combobox", { name: "Gender" }));
    await ui.click(await screen.findByRole("option", { name: "Female" }));
    fireEvent.change(screen.getByLabelText("Date of birth"), { target: { value: "2015-03-02" } });
    await ui.click(screen.getByRole("button", { name: "Create" }));

    expect(await screen.findByText("A student with this name and birth date exists: 2026-0042.")).toBeInTheDocument();
    expect(screen.getByText("This student may already exist")).toBeInTheDocument();
    expect(replace).not.toHaveBeenCalled();

    await ui.click(screen.getByRole("button", { name: "Create anyway" }));
    await waitFor(() => expect(replace).toHaveBeenCalledWith("/students/56"));
    const [first, second] = posts(fetch);
    expect(first).toMatchObject({ schoolId: 1, nameKh: "សុខ ដារា", gender: "F", dateOfBirth: "2015-03-02" });
    expect(first.confirmDuplicate).toBeUndefined();
    expect(first.sensitive).toBeUndefined();
    expect(second).toMatchObject({ ...first, confirmDuplicate: true });
  });

  it("never renders the sensitive section when the server says it is not visible", async () => {
    studentRoutes(["STUDENT_EDIT", "STUDENT_SENSITIVE_VIEW"]);
    renderWithProviders(<StudentForm student={{ ...STUDENT, sensitiveVisible: false }} />);
    expect(await screen.findByLabelText("Name (Khmer)")).toBeInTheDocument();
    expect(screen.queryByTestId("sensitive-section")).not.toBeInTheDocument();
    expect(screen.queryByText("Protected information")).not.toBeInTheDocument();
    expect(screen.queryByLabelText(/Ethnicity/)).not.toBeInTheDocument();
  });

  it("shows the sensitive section when visible and sends all class S fields when they change", async () => {
    const fetch = studentRoutes(["STUDENT_EDIT", "STUDENT_SENSITIVE_VIEW"], [
      ["PATCH", "/api/v1/students/55", (b) => json(200, { ...STUDENT, ...(b as object), version: 4 })],
    ]);
    renderWithProviders(<StudentForm student={{
      ...STUDENT,
      sensitiveVisible: true,
      sensitive: { ethnicity: "Khmer", hasDisability: false, disabilityNote: null, isIdPoor: false, idPoorLevel: null, idPoorNumber: null },
    }} />);
    expect(await screen.findByTestId("sensitive-section")).toBeInTheDocument();
    expect(screen.getByLabelText(/Ethnicity/)).toHaveValue("Khmer");

    const ui = userEvent.setup();
    await ui.click(screen.getByRole("switch", { name: "ID Poor household" }));
    await ui.type(screen.getByLabelText(/ID Poor card number/), "IDP-1");
    await ui.click(screen.getByRole("button", { name: "Save" }));

    await waitFor(() => expect(fetch.mock.calls.some(([, i]) => i?.method === "PATCH")).toBe(true));
    const patch = fetch.mock.calls.find(([, i]) => i?.method === "PATCH")!;
    expect(JSON.parse(String(patch[1]!.body))).toEqual({
      version: 3,
      sensitive: { ethnicity: "Khmer", hasDisability: false, isIdPoor: true, idPoorNumber: "IDP-1" },
    });
  });

  it("replaces a temporary ID with the official one", async () => {
    const fetch = studentRoutes(["STUDENT_EDIT"], [
      ["PATCH", "/api/v1/students/55", () => json(200, { ...STUDENT, studentCode: "2026-0100", temporary: false, version: 4 })],
    ]);
    renderWithProviders(<StudentForm student={STUDENT} />);
    const code = await screen.findByLabelText(/Student ID/);
    expect(screen.getByText(/This is a temporary ID/)).toBeInTheDocument();
    const ui = userEvent.setup();
    await ui.clear(code);
    await ui.type(code, "២០២៦-០១០០");
    await ui.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(fetch.mock.calls.some(([, i]) => i?.method === "PATCH")).toBe(true));
    const patch = fetch.mock.calls.find(([, i]) => i?.method === "PATCH")!;
    expect(JSON.parse(String(patch[1]!.body))).toEqual({ version: 3, studentCode: "2026-0100" });
  });
});
