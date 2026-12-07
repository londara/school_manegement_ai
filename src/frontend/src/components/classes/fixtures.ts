// req: FR-CLS-001..006 — shared test data for the class screens.
import type { ClassDetail, ClassStudent } from "@/lib/types";
import { json, type routeFetch } from "@/test/render";

export const GRADES = [
  { id: "7", levelId: "2", nameKh: "ថ្នាក់ទី៧", nameEn: "Grade 7" },
  { id: "10", levelId: "3", nameKh: "ថ្នាក់ទី១០", nameEn: "Grade 10" },
];
export const TRACKS = [
  { id: "1", code: "SCI", nameKh: "វិទ្យាសាស្ត្រ", nameEn: "Science" },
  { id: "2", code: "SOC", nameKh: "សង្គម", nameEn: "Social science" },
];
export const STAFF = {
  items: [
    { assignmentId: "a1", staffId: "31", staffCode: null, nameKh: "សុខ ដារា", nameLatin: "Sok Dara", gender: "F",
      position: "TEACHER", startDate: "2020-01-01", hasLogin: true },
    { assignmentId: "a2", staffId: "32", staffCode: null, nameKh: "ចាន់ វិបុល", nameLatin: "Chan Vibol", gender: "M",
      position: "TEACHER", startDate: "2020-01-01", hasLogin: true },
  ],
  page: { limit: 200, nextCursor: null, hasMore: false },
};

export const CLASS: ClassDetail = {
  id: "50", schoolId: "9", academicYearId: "3", name: "7A", gradeId: 7, trackId: null, shift: "MORNING",
  homeroomId: null, homeroomName: null, room: null, students: 1, girls: 1, version: 2,
};

export const STUDENT: ClassStudent = {
  enrollmentId: "700", studentId: "100", studentCode: "S100", nameKh: "កែវ ស្រីនាង", nameLatin: "Keo Sreyneang",
  gender: "F", dateOfBirth: "2013-02-01", repeater: false, version: 1,
};

/** Reference data routes most class screens load. */
export const reference: Parameters<typeof routeFetch>[0] = [
  ["GET", "/api/v1/grades", () => json(200, GRADES)],
  ["GET", "/api/v1/tracks", () => json(200, TRACKS)],
  ["GET", "/api/v1/schools/9/staff", () => json(200, STAFF)],
];

/** A logged-in user; {@code schoolId} gives a school role (null = nationwide user). */
export function me(permissions: string[], schoolId: string | null = "9") {
  return {
    id: "1", username: "u", displayName: "User", phone: null, email: null, preferredLanguage: "en",
    mustChangePassword: false, permissions,
    roles: schoolId
      ? [{ code: "SCHOOL_ADMIN", nameKh: "", nameEn: "", scopeType: "SCHOOL", scopeId: schoolId }]
      : [{ code: "SUPER_ADMIN", nameKh: "", nameEn: "", scopeType: "NATIONAL", scopeId: null }],
  };
}

export const YEARS = {
  items: [
    { id: "3", name: "2026-2027", startDate: "2026-11-01", endDate: "2027-08-31", current: true },
    { id: "2", name: "2025-2026", startDate: "2025-11-01", endDate: "2026-08-31", current: false },
  ],
};

const classRow = (id: string, name: string, gradeId: number, extra = {}) => ({
  id, name, gradeId, trackId: null, shift: "MORNING", homeroomId: null, homeroomName: null, room: null, students: 30,
  ...extra,
});
export const CLASS_LIST = {
  academicYearId: "3",
  items: [
    classRow("50", "7A", 7, { homeroomId: "31", homeroomName: "សុខ ដារា" }),
    classRow("51", "7B", 7, { shift: "AFTERNOON" }),
    classRow("60", "10A", 10, { trackId: "1" }),
  ],
};
