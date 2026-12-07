// req: FR-ADM-005..007 — shared test data for the academic setup tab tests (not used by the app).
import type { AcademicYear, Me } from "@/lib/types";

const base: Omit<Me, "roles" | "permissions"> = {
  id: "1", username: "u", displayName: "User", phone: null, email: null, preferredLanguage: "en", mustChangePassword: false,
};

/** National user who may change everything. */
export const ADMIN: Me = {
  ...base,
  roles: [{ code: "SUPER_ADMIN", nameKh: "", nameEn: "", scopeType: "NATIONAL", scopeId: null }],
  permissions: ["SYSTEM_ADMIN", "CURRICULUM_MANAGE"],
};

/** School role: read-only even with the permissions (calendar and curriculum are national data). */
export const SCHOOL_USER: Me = {
  ...base,
  roles: [{ code: "SCHOOL_ADMIN", nameKh: "", nameEn: "", scopeType: "SCHOOL", scopeId: "9" }],
  permissions: ["SYSTEM_ADMIN", "CURRICULUM_MANAGE"],
};

export const YEARS: AcademicYear[] = [
  { id: "2", name: "2025-2026", startDate: "2025-11-01", endDate: "2026-08-31", current: true },
  { id: "1", name: "2024-2025", startDate: "2024-11-01", endDate: "2025-08-31", current: false },
];
