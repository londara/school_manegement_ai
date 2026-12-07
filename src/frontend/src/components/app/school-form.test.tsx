// req: S1-T15, FR-ORG-001, API-SCH-03/04/05 (create, PATCH with version, levels)
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { School } from "@/lib/types";
import { SchoolForm } from "./school-form";

const replace = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ replace, push: vi.fn(), back: vi.fn() }) }));

const SCHOOL: School = {
  id: "9", emisCode: "120101", nameKh: "វិទ្យាល័យ ក", nameEn: "High School A", districtId: "101", provinceId: "1",
  communeId: null, village: null, phone: null, email: null, active: true, levelIds: ["3"], version: 4,
};

const reference = (extra: Parameters<typeof routeFetch>[0] = []) => routeFetch([
  ["GET", "/api/v1/provinces", () => json(200, [{ id: "1", parentId: null, code: "12", nameKh: "ភ្នំពេញ", nameEn: "Phnom Penh" }])],
  ["GET", "/api/v1/provinces/1/districts", () => json(200, [{ id: "101", parentId: "1", code: "1201", nameKh: "ដូនពេញ", nameEn: "Doun Penh" }])],
  ["GET", "/api/v1/districts/101/communes", () => json(200, [])],
  ["GET", "/api/v1/education-levels", () => json(200, [
    { id: "2", code: "LOWER", nameKh: "អនុវិទ្យាល័យ", nameEn: "Lower secondary", firstGrade: 7, lastGrade: 9 },
    { id: "3", code: "UPPER", nameKh: "វិទ្យាល័យ", nameEn: "Upper secondary", firstGrade: 10, lastGrade: 12 },
  ])],
  ...extra,
]);

describe("SchoolForm", () => {
  beforeEach(() => {
    replace.mockReset();
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("checks required fields before creating", async () => {
    const fetch = reference();
    renderWithProviders(<SchoolForm />);
    await userEvent.setup().click(screen.getByRole("button", { name: "Create" }));
    expect((await screen.findAllByText("Please fill this in.")).length).toBeGreaterThanOrEqual(3);
    expect(fetch.mock.calls.some(([, i]) => i?.method === "POST")).toBe(false);
  });

  it("sends only the changed fields with the version, then the new levels", async () => {
    const fetch = reference([
      ["PATCH", "/api/v1/schools/9", (b) => json(200, { ...SCHOOL, ...(b as object), version: 5 })],
      ["PUT", "/api/v1/schools/9/levels", (b) => json(200, { ...SCHOOL, levelIds: ["2", "3"], version: 6, ...(b as object) })],
    ]);
    renderWithProviders(<SchoolForm school={SCHOOL} />);
    const ui = userEvent.setup();
    const nameEn = screen.getByLabelText("Name (English)");
    await ui.clear(nameEn);
    await ui.type(nameEn, "High School B");
    await ui.type(screen.getByLabelText("Phone"), "០១២ ៣៤៥ ៦៧៨");
    await ui.click(await screen.findByRole("checkbox", { name: "Lower secondary" }));
    await ui.click(screen.getByRole("button", { name: "Save" }));

    await waitFor(() => expect(fetch.mock.calls.some(([u]) => u === "/api/v1/schools/9/levels")).toBe(true));
    const patch = fetch.mock.calls.find(([, i]) => i?.method === "PATCH")!;
    expect(JSON.parse(String(patch[1]!.body))).toEqual({ version: 4, nameEn: "High School B", phone: "012 345 678" });
    const put = fetch.mock.calls.find(([, i]) => i?.method === "PUT")!;
    expect(JSON.parse(String(put[1]!.body)).levelIds.sort()).toEqual([2, 3]);
  });

  it("shows the conflict message when someone else saved first", async () => {
    reference([["PATCH", "/api/v1/schools/9", () =>
      json(409, { code: "VERSION_CONFLICT", detail: "Someone else changed this school." })]]);
    renderWithProviders(<SchoolForm school={SCHOOL} />);
    const ui = userEvent.setup();
    await ui.type(screen.getByLabelText("Village"), "Phum 1");
    await ui.click(screen.getByRole("button", { name: "Save" }));
    expect(await screen.findByText("Someone else changed this school.")).toBeInTheDocument();
  });

  it("is read-only without SCHOOL_MANAGE", async () => {
    reference();
    renderWithProviders(<SchoolForm school={SCHOOL} readOnly />);
    expect(screen.getByLabelText("Name (Khmer)")).toBeDisabled();
    expect(screen.queryByRole("button", { name: "Save" })).not.toBeInTheDocument();
  });
});
