// req: S4-T06, FR-SCO-001/002, BR-031 (0..max), BR-033 (absent), PM 2026-12-08 (2 decimals), NFR-USE-03 (weak
// internet), API-SCO-02 (whole-sheet save with Idempotency-Key)
import { api, newIdempotencyKey, type RetryOptions, withRetry } from "./api";
import { formatNumber, type Locale, toWesternDigits } from "./khmer";
import type { ScoreSheet } from "./types";

/** Why a typed score cannot be saved (checked again by the server). */
export type ScoreProblem = "format" | "max" | "decimals";

/** A typed score: nothing yet, a number, or a problem. */
export type ParsedScore = { kind: "empty" } | { kind: "ok"; value: number } | { kind: "bad"; problem: ScoreProblem };

/**
 * Reads what the teacher typed: Khmer or Western digits, "." or "," as the decimal mark. Negative numbers and
 * letters are a format problem; more than {@code max} or more decimals than allowed are problems too.
 */
export function parseScore(text: string, max: number, decimals: number): ParsedScore {
  const plain = toWesternDigits(text).trim().replace(",", ".");
  if (plain === "") return { kind: "empty" };
  if (!/^\d+(\.\d*)?$|^\.\d+$/.test(plain)) return { kind: "bad", problem: "format" };
  const [, fraction = ""] = plain.split(".");
  if (fraction.replace(/0+$/, "").length > decimals) return { kind: "bad", problem: "decimals" };
  const value = Number(plain);
  if (value > max) return { kind: "bad", problem: "max" };
  return { kind: "ok", value };
}

/** A score as the reader writes it: Khmer digits in Khmer. */
export function scoreText(value: number | null | undefined, locale: Locale): string {
  return value === null || value === undefined ? "" : formatNumber(value, locale);
}

/** One row of the save request: a score or absent. Students left out have no score. */
export type ScoreEntry = { enrollmentId: string; score: number | null; isAbsent: boolean };

/** Saves a whole sheet, trying again on a weak connection with the same Idempotency-Key. */
export async function saveScores(
  classId: string,
  periodId: string,
  subjectId: string,
  body: { version: number | null; scores: ScoreEntry[] },
  key: string = newIdempotencyKey(),
  options: RetryOptions = {},
): Promise<ScoreSheet> {
  return withRetry(() => api<ScoreSheet>(`/api/v1/classes/${classId}/scores`, {
    method: "PUT",
    query: { assessmentPeriodId: periodId, subjectId },
    body,
    idempotencyKey: key,
  }), options);
}

/** The row index of a server field problem such as {@code scores[3].score}, or -1. */
export function rowOf(field: string): number {
  const match = /^scores\[(\d+)]/.exec(field);
  return match ? Number(match[1]) : -1;
}
