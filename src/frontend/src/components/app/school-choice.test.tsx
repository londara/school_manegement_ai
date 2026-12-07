// req: API §4 (scope) — school screens work on the user's own school, or one a nationwide user picks.
import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Me } from "@/lib/types";
import { SchoolChoice, useSchoolHref, useSchoolId } from "./school-choice";

const replace = vi.fn();
let search = "";
vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace, push: vi.fn() }),
  usePathname: () => "/students",
  useSearchParams: () => new URLSearchParams(search),
}));

function me(roles: Me["roles"]): Me {
  return {
    id: "1", username: "u", displayName: "U", phone: null, email: null, preferredLanguage: "en",
    mustChangePassword: false, permissions: ["STUDENT_VIEW"], roles,
  };
}

const DIRECTOR = me([{ code: "SCHOOL_DIRECTOR", nameKh: "", nameEn: "", scopeType: "SCHOOL", scopeId: "7" }]);
const ADMIN = me([{ code: "SUPER_ADMIN", nameKh: "", nameEn: "", scopeType: "SYSTEM", scopeId: null }]);

function Probe() {
  const id = useSchoolId();
  const href = useSchoolHref();
  return <p>school={id ?? "none"} link={href("/students/new")} query={href("/students?x=1")}</p>;
}

describe("school choice", () => {
  beforeEach(() => {
    replace.mockReset();
    search = "";
  });

  it("school staff work on their own school and see no picker", async () => {
    routeFetch([["GET", "/api/v1/me", () => json(200, DIRECTOR)]]);
    renderWithProviders(<><SchoolChoice /><Probe /></>);
    expect(await screen.findByText(/school=7/)).toBeInTheDocument();
    expect(screen.getByText(/link=\/students\/new /)).toBeInTheDocument();
    expect(screen.queryByRole("combobox")).not.toBeInTheDocument();
  });

  it("nationwide users pick a school; the choice goes into the URL and links keep it", async () => {
    search = "school=42";
    routeFetch([
      ["GET", "/api/v1/me", () => json(200, ADMIN)],
      ["GET", "/api/v1/schools", () => json(200, {
        items: [{ id: "42", emisCode: "E42", nameKh: "សាលា ៤២", nameEn: "School 42", districtId: "1", provinceId: "1", active: true },
          { id: "43", emisCode: null, nameKh: "សាលា ៤៣", nameEn: null, districtId: "1", provinceId: "1", active: true }],
        page: { limit: 20, nextCursor: null, hasMore: false },
      })],
    ]);
    renderWithProviders(<><SchoolChoice /><Probe /></>);
    expect(await screen.findByText(/school=42/)).toBeInTheDocument();
    expect(screen.getByText(/link=\/students\/new\?school=42/)).toBeInTheDocument();
    expect(screen.getByText(/query=\/students\?x=1&school=42/)).toBeInTheDocument();

    await userEvent.click(await screen.findByRole("combobox"));
    await userEvent.click(await screen.findByRole("option", { name: "សាលា ៤៣" }));
    expect(replace).toHaveBeenCalledWith("/students?school=43");
  });

  it("without a choice a nationwide user has no school yet", async () => {
    routeFetch([
      ["GET", "/api/v1/me", () => json(200, ADMIN)],
      ["GET", "/api/v1/schools", () => json(200, { items: [], page: { limit: 20, nextCursor: null, hasMore: false } })],
    ]);
    renderWithProviders(<><SchoolChoice /><Probe /></>);
    expect(await screen.findByText(/school=none/)).toBeInTheDocument();
    expect(await screen.findByRole("combobox")).toBeInTheDocument();
  });
});
