// req: FR-ADM-004, FR-STU-001 — shared test data for the people component tests (not used by the app).
import { json, routeFetch } from "@/test/render";
import type { Me, School, Student } from "@/lib/types";

type Routes = Parameters<typeof routeFetch>[0];

/** A school admin of school 1 with the given permissions. */
export const meWith = (permissions: string[]): Me => ({
  id: "7", username: "admin1", displayName: "Admin", phone: null, email: null, preferredLanguage: "en",
  mustChangePassword: false, permissions,
  roles: [{ code: "SCHOOL_ADMIN", nameKh: "", nameEn: "School admin", scopeType: "SCHOOL", scopeId: "1" }],
});

export const SCHOOL: School = {
  id: "1", emisCode: "120101", nameKh: "សាលា ក", nameEn: "School A", districtId: "101", provinceId: "12",
  communeId: null, village: null, phone: null, email: null, active: true, levelIds: ["1"], version: 1,
};

export const STUDENT: Student = {
  id: "55", studentCode: "TMP-2026-0001", temporary: true, schoolId: "1", nameKh: "សុខ ដារា", nameLatin: "Sok Dara",
  gender: "F", dateOfBirth: "2015-03-02", placeOfBirth: null, communeId: null, village: null, addressDetail: null,
  classId: null, className: null, gradeId: null, sensitiveVisible: false, sensitive: null, codeChanges: [], version: 3,
  hasLogin: false,
};

/** /me, the school and the place lists every student form needs, plus the test's own routes. */
export const studentRoutes = (permissions: string[], extra: Routes = []) => routeFetch([
  ["GET", "/api/v1/me", () => json(200, meWith(permissions))],
  ["GET", "/api/v1/schools/1", () => json(200, SCHOOL)],
  ["GET", "/api/v1/provinces", () => json(200, [{ id: "12", parentId: null, code: "12", nameKh: "ភ្នំពេញ", nameEn: "Phnom Penh" }])],
  ["GET", "/api/v1/provinces/12/districts", () => json(200, [{ id: "101", parentId: "12", code: "1201", nameKh: "ដូនពេញ", nameEn: "Doun Penh" }])],
  ["GET", "/api/v1/districts/101/communes", () => json(200, [{ id: "1001", parentId: "101", code: "120101", nameKh: "ផ្សារថ្មី", nameEn: "Phsar Thmei" }])],
  ...extra,
]);
