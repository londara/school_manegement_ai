// req: FR-ATT-001..004, BR-024/025 (date window), AMB-001, NFR-USE-03 (slow connection), API §8 (Idempotency-Key)
import { api, ApiError, newIdempotencyKey } from "./api";
import type { AcademicYear, AttendanceSheet, AttendanceStatus, Me } from "./types";

/** Schools work in Cambodia time; the browser may be anywhere (and the server clock is UTC). */
export const SCHOOL_ZONE = "Asia/Phnom_Penh";

/** Days back a teacher may still take or correct attendance (backend TEACHER_DAYS_BACK). */
export const TEACHER_DAYS_BACK = 3;

/** One tap moves a student to the next status (FR-ATT-001: present by default). */
export const NEXT_STATUS: Record<AttendanceStatus, AttendanceStatus> = {
  PRESENT: "LATE",
  LATE: "ABSENT_PERMISSION",
  ABSENT_PERMISSION: "ABSENT_NO_PERMISSION",
  ABSENT_NO_PERMISSION: "PRESENT",
};

/** Today in Cambodia as YYYY-MM-DD. */
export function schoolToday(now: Date = new Date()): string {
  return new Intl.DateTimeFormat("en-CA", { timeZone: SCHOOL_ZONE, year: "numeric", month: "2-digit", day: "2-digit" })
    .format(now);
}

/** A YYYY-MM-DD date moved by whole days. */
export function addDays(date: string, days: number): string {
  const d = new Date(`${date}T00:00:00Z`);
  d.setUTCDate(d.getUTCDate() + days);
  return d.toISOString().slice(0, 10);
}

/** Time of day (HH:mm) of an instant, in Cambodia time. */
export function schoolTime(instant: string): string {
  return new Intl.DateTimeFormat("en-GB", { timeZone: SCHOOL_ZONE, hour: "2-digit", minute: "2-digit", hour12: false })
    .format(new Date(instant));
}

/** AMB-001: the school director (or a nationwide role) may correct any date of the year. */
export function isDirector(me: Me | undefined): boolean {
  return !!me?.roles.some((r) => r.code === "SCHOOL_DIRECTOR" || r.scopeType === "NATIONAL");
}

/**
 * The dates the date picker offers: teachers today and {@link TEACHER_DAYS_BACK} days back, directors the whole
 * year up to today. The backend still decides; this only keeps the picker honest.
 */
export function dateWindow(me: Me | undefined, year: AcademicYear | undefined, today: string): { min: string; max: string } {
  const first = isDirector(me) ? (year?.startDate ?? addDays(today, -366)) : addDays(today, -TEACHER_DAYS_BACK);
  const min = year && year.startDate > first ? year.startDate : first;
  const max = year && year.endDate < today ? year.endDate : today;
  return { min, max };
}

/** The late / absent students of a sheet, as the save request wants them. */
export type Absence = { enrollmentId: string; status: Exclude<AttendanceStatus, "PRESENT">; note?: string };

const wait = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

/** A failure worth trying again with the same key: no answer, a server error, or the first try still running. */
function retryable(error: unknown): boolean {
  if (!(error instanceof ApiError)) return true;
  return error.status >= 500 || error.code === "REQUEST_IN_PROGRESS";
}

/**
 * Saves a sheet. On a weak connection it tries again (up to {@code attempts} times, waiting 1 s, 2 s, …) with the
 * same Idempotency-Key, so a save that reached the server is never done twice.
 */
export async function saveSheet(
  classId: string,
  date: string,
  body: { version: number | null; absences: Absence[] },
  key: string = newIdempotencyKey(),
  options: { attempts?: number; pause?: (ms: number) => Promise<unknown> } = {},
): Promise<AttendanceSheet> {
  const attempts = options.attempts ?? 4;
  const pause = options.pause ?? wait;
  for (let i = 0; ; i++) {
    try {
      return await api<AttendanceSheet>(`/api/v1/classes/${classId}/attendance`, {
        method: "PUT",
        query: { date },
        body,
        idempotencyKey: key,
      });
    } catch (error) {
      if (!retryable(error) || i >= attempts - 1) throw error;
      await pause(1000 * 2 ** i);
    }
  }
}
