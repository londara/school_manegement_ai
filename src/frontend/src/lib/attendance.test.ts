// req: S3-T08, BR-024/025, AMB-001, NFR-USE-03 (weak internet: retry with the same Idempotency-Key)
import { describe, expect, it, vi } from "vitest";
import { json, routeFetch } from "@/test/render";
import { addDays, dateWindow, isDirector, NEXT_STATUS, saveSheet, schoolTime, schoolToday } from "./attendance";
import type { AcademicYear, Me } from "./types";

const me = (code: string, scopeType = "SCHOOL"): Me => ({
  id: "1", username: "u", displayName: "U", phone: null, email: null, preferredLanguage: "en",
  mustChangePassword: false, permissions: [], roles: [{ code, nameKh: code, nameEn: code, scopeType, scopeId: "9" }],
});
const YEAR: AcademicYear = { id: "3", name: "2026-2027", startDate: "2026-11-01", endDate: "2027-08-31", current: true };

describe("attendance dates", () => {
  it("uses Cambodia time for today (UTC+7)", () => {
    expect(schoolToday(new Date("2026-12-07T16:59:00Z"))).toBe("2026-12-07");
    expect(schoolToday(new Date("2026-12-07T17:00:00Z"))).toBe("2026-12-08");
    expect(schoolTime("2026-12-08T00:30:00Z")).toBe("07:30");
  });

  it("moves dates by days across months and years", () => {
    expect(addDays("2026-12-31", 1)).toBe("2027-01-01");
    expect(addDays("2026-03-01", -1)).toBe("2026-02-28");
  });

  it("cycles present → late → with permission → without permission → present", () => {
    expect(NEXT_STATUS.PRESENT).toBe("LATE");
    expect(NEXT_STATUS.LATE).toBe("ABSENT_PERMISSION");
    expect(NEXT_STATUS.ABSENT_PERMISSION).toBe("ABSENT_NO_PERMISSION");
    expect(NEXT_STATUS.ABSENT_NO_PERMISSION).toBe("PRESENT");
  });

  it("gives teachers 3 days back and directors the whole year, never the future", () => {
    expect(dateWindow(me("TEACHER"), YEAR, "2026-12-08")).toEqual({ min: "2026-12-05", max: "2026-12-08" });
    expect(dateWindow(me("SCHOOL_DIRECTOR"), YEAR, "2026-12-08")).toEqual({ min: "2026-11-01", max: "2026-12-08" });
    expect(dateWindow(me("SUPER_ADMIN", "NATIONAL"), YEAR, "2026-12-08").min).toBe("2026-11-01");
    // the first days of the year: not before the year starts
    expect(dateWindow(me("TEACHER"), YEAR, "2026-11-02")).toEqual({ min: "2026-11-01", max: "2026-11-02" });
    // after the year ended: not after its end
    expect(dateWindow(me("SCHOOL_DIRECTOR"), YEAR, "2027-09-10").max).toBe("2027-08-31");
    // no year known yet: teachers still get their window
    expect(dateWindow(me("TEACHER"), undefined, "2026-12-08")).toEqual({ min: "2026-12-05", max: "2026-12-08" });
    expect(isDirector(undefined)).toBe(false);
  });
});

describe("saveSheet", () => {
  const body = { version: null, absences: [{ enrollmentId: "1", status: "LATE" as const }] };
  const sheet = { classId: "50", date: "2026-12-08" };
  const keyOf = (call: unknown[]) => ((call[1] as RequestInit).headers as Record<string, string>)["Idempotency-Key"];

  it("tries again with the same key when the connection drops, then returns the sheet", async () => {
    let calls = 0;
    const fetch = routeFetch([
      ["GET", "/api/v1/auth/csrf", () => json(200, { token: "t" })],
      ["PUT", "/api/v1/classes/50/attendance", () => {
        calls++;
        if (calls === 1) throw new TypeError("Failed to fetch");
        if (calls === 2) return json(503, { code: "INTERNAL_ERROR", detail: "busy" });
        return json(200, sheet);
      }],
    ]);
    const pause = vi.fn(async () => {});
    await expect(saveSheet("50", "2026-12-08", body, "key-12345678", { pause })).resolves.toEqual(sheet);
    const puts = fetch.mock.calls.filter((c) => (c[1] as RequestInit).method === "PUT");
    expect(puts.map(keyOf)).toEqual(["key-12345678", "key-12345678", "key-12345678"]);
    expect(String(puts[0][0])).toBe("/api/v1/classes/50/attendance?date=2026-12-08");
    expect(pause).toHaveBeenNthCalledWith(1, 1000);
    expect(pause).toHaveBeenNthCalledWith(2, 2000);
  });

  it("does not retry a refusal and gives up after the last attempt", async () => {
    routeFetch([
      ["GET", "/api/v1/auth/csrf", () => json(200, { token: "t" })],
      ["PUT", "/api/v1/classes/50/attendance", () => json(409, { code: "VERSION_CONFLICT", detail: "changed" })],
    ]);
    const pause = vi.fn(async () => {});
    await expect(saveSheet("50", "2026-12-08", body, "key-12345678", { pause })).rejects.toMatchObject({ code: "VERSION_CONFLICT" });
    expect(pause).not.toHaveBeenCalled();

    const fetch = routeFetch([
      ["GET", "/api/v1/auth/csrf", () => json(200, { token: "t" })],
      ["PUT", "/api/v1/classes/50/attendance", () => { throw new TypeError("offline"); }],
    ]);
    await expect(saveSheet("50", "2026-12-08", body, undefined, { attempts: 2, pause })).rejects.toThrow("offline");
    const puts = fetch.mock.calls.filter((c) => (c[1] as RequestInit).method === "PUT");
    expect(puts).toHaveLength(2);
    expect(keyOf(puts[0])).toBe(keyOf(puts[1]));
  });
});
