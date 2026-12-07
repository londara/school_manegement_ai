// req: ERR-04, BR-050, NFR-USE-01, FR-AUTH-006
import { act, renderHook, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { toast } from "sonner";
import { describe, expect, it, vi } from "vitest";
import { TempPasswordDialog } from "@/components/app/dialogs";
import { callerSchool, roleBody, roleProblem } from "@/components/app/role-fields";
import { renderWithProviders } from "@/test/render";
import { ApiError } from "./api";
import { applyServerErrors, errorText, toastError } from "./errors";
import { setLocale, useLocaleState } from "./locale-store";
import type { Me, RoleItem } from "./types";

const t = (key: string, values?: Record<string, string>) => (values ? `${key}:${JSON.stringify(values)}` : key);

describe("errors", () => {
  it("shows the server message, or a network hint", () => {
    expect(errorText(new ApiError(409, "VERSION_CONFLICT", "Changed by someone else"), t)).toBe("Changed by someone else");
    expect(errorText(new TypeError("x"), t)).toBe("common.networkError");
  });

  it("toasts with the code and request ID", () => {
    const spy = vi.spyOn(toast, "error").mockReturnValue(1);
    toastError(new ApiError(403, "FORBIDDEN", "No", "req-1"), t);
    expect(spy).toHaveBeenCalledWith("No", { description: 'common.requestCode:{"code":"FORBIDDEN"} · req-1' });
  });

  it("puts field problems on known fields; unknown ones become a toast", () => {
    const spy = vi.spyOn(toast, "error").mockReturnValue(1);
    const setError = vi.fn();
    const known = new ApiError(422, "VALIDATION_FAILED", "Bad", undefined,
      [{ field: "username", code: "USERNAME_TAKEN", message: "Taken" }]);
    expect(applyServerErrors(known, setError, ["username"], t)).toBe(true);
    expect(setError).toHaveBeenCalledWith("username", { type: "server", message: "Taken" });
    expect(spy).not.toHaveBeenCalled();

    const other = new ApiError(422, "VALIDATION_FAILED", "Bad", undefined,
      [{ field: "role.schoolId", code: "X", message: "x" }]);
    expect(applyServerErrors(other, setError, ["username"], t)).toBe(false);
    expect(spy).toHaveBeenCalledOnce();
  });
});

const ROLES: RoleItem[] = [
  { id: "1", code: "TEACHER", nameKh: "គ្រូ", nameEn: "Teacher", scopeType: "SCHOOL", rank: 30, permissions: [] },
  { id: "2", code: "DISTRICT_OFFICER", nameKh: "ស", nameEn: "District", scopeType: "DISTRICT", rank: 60, permissions: [] },
  { id: "3", code: "PROVINCE_OFFICER", nameKh: "ខ", nameEn: "Province", scopeType: "PROVINCE", rank: 70, permissions: [] },
  { id: "4", code: "NATIONAL_VIEWER", nameKh: "ជ", nameEn: "National", scopeType: "NATIONAL", rank: 80, permissions: [] },
];

describe("role helpers", () => {
  it("names the missing scope field", () => {
    expect(roleProblem({ roleCode: "" }, ROLES)).toBe("roleCode");
    expect(roleProblem({ roleCode: "TEACHER" }, ROLES)).toBe("schoolId");
    expect(roleProblem({ roleCode: "DISTRICT_OFFICER", provinceId: "1" }, ROLES)).toBe("districtId");
    expect(roleProblem({ roleCode: "PROVINCE_OFFICER" }, ROLES)).toBe("provinceId");
    expect(roleProblem({ roleCode: "NATIONAL_VIEWER" }, ROLES)).toBeNull();
  });

  it("sends only the scope ID the role needs", () => {
    const all = { schoolId: "5", districtId: "6", provinceId: "7" };
    expect(roleBody({ roleCode: "TEACHER", ...all }, ROLES)).toEqual(
      { roleCode: "TEACHER", schoolId: "5", districtId: undefined, provinceId: undefined });
    expect(roleBody({ roleCode: "DISTRICT_OFFICER", ...all }, ROLES)).toMatchObject({ districtId: "6", schoolId: undefined });
  });

  it("defaults new users to the caller's school", () => {
    const me = { roles: [{ code: "DIRECTOR", nameKh: "", nameEn: "", scopeType: "SCHOOL", scopeId: "42" }] } as Me;
    expect(callerSchool(me)).toBe("42");
    expect(callerSchool(undefined)).toBeUndefined();
  });
});

describe("locale store", () => {
  it("starts in Khmer and remembers the choice", () => {
    const { result } = renderHook(() => useLocaleState());
    expect(result.current).toBe("km");
    act(() => setLocale("en"));
    expect(result.current).toBe("en");
    expect(window.localStorage.getItem("sms-locale")).toBe("en");
    act(() => setLocale("km"));
  });
});

describe("TempPasswordDialog", () => {
  it("shows the password once and copies it", async () => {
    const ui = userEvent.setup(); // installs its own clipboard, so the spy goes on after it
    const writeText = vi.spyOn(navigator.clipboard, "writeText").mockResolvedValue(undefined);
    const onClose = vi.fn();
    renderWithProviders(<TempPasswordDialog name="Dara" password="Xy7-pQ2-mN4" onClose={onClose} />);
    expect(screen.getByTestId("temp-password")).toHaveTextContent("Xy7-pQ2-mN4");
    expect(screen.getByText(/Give this password to Dara/)).toBeInTheDocument();
    await ui.click(screen.getByRole("button", { name: "Copy" }));
    expect(writeText).toHaveBeenCalledWith("Xy7-pQ2-mN4");
    expect(await screen.findByRole("button", { name: "Copied" })).toBeInTheDocument();
    await ui.click(screen.getAllByRole("button", { name: "Close" })[0]);
    expect(onClose).toHaveBeenCalled();
  });

  it("stays closed without a password", () => {
    renderWithProviders(<TempPasswordDialog name="Dara" password={null} onClose={() => {}} />);
    expect(screen.queryByTestId("temp-password")).not.toBeInTheDocument();
  });
});
