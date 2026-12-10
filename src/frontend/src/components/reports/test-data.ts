// req: TEST-PLAN §3 — shared report figures for the report and home page tests (not used by the app).
import type { AreaDashboard, ReportTotals, SchoolDashboard, SchoolReport } from "@/lib/types";

/** Counts with every measure set to a distinct number. */
export const totals = (students: number, over: Partial<ReportTotals> = {}): ReportTotals => ({
  studentsTotal: students, studentsFemale: Math.floor(students / 2),
  repeatersTotal: 4, repeatersFemale: 1, dropoutsTotal: 3, dropoutsFemale: 2,
  idPoorTotal: 9, idPoorFemale: 5, disabilityTotal: 2, disabilityFemale: 0,
  transferredIn: 6, transferredOut: 7, classes: 8, ...over,
});

/** The dashboard of school 1: one school day with one class still to take attendance, scores in progress. */
export const SCHOOL_DASHBOARD: SchoolDashboard = {
  schoolId: "1", academicYearId: "5", dataAsOf: "2026-12-10T01:05:00+07:00",
  totals: totals(320),
  grades: [{ gradeId: 7, totals: totals(160) }, { gradeId: 8, totals: totals(160) }],
  today: {
    date: "2026-12-10", schoolDay: true, attendanceRate: "93.5", absent: 21, late: 4, classesTaken: 7,
    classesMissing: [{ classId: "31", className: "8B", gradeId: 8 }],
  },
  scores: { periodId: "2", periodNameKh: "ខែធ្នូ", periodNameEn: "December", classes: 8, completeClasses: 5, locked: false },
  todayAsOf: "2026-12-10T09:30:00+07:00",
};

/** A dashboard of an area with two rows below it. */
export const areaDashboard = (level: AreaDashboard["level"], areaId: string | null, rows: [string, string][]): AreaDashboard => ({
  level, areaId, academicYearId: "5", dataAsOf: "2026-12-10T01:05:00+07:00", totals: totals(5000),
  rows: rows.map(([id, name], i) => ({ id, nameKh: name, nameEn: name, totals: totals(1000 + i) })),
});

/** One school in the enrollment or dropout report. */
export const schoolReport = (schoolId: string, name: string): SchoolReport => ({
  schoolId, schoolNameKh: name, emisCode: "120301", districtId: "1203",
  grades: [{ gradeId: 7, totals: totals(150) }], totals: totals(150), dataAsOf: "2026-12-10T01:05:00+07:00",
});
