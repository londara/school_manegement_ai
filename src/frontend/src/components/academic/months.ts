// req: FR-ADM-006 (monthly tests named by month), API-CAL-04/05
// Month names are data (both languages are needed at once for nameKh / nameEn suggestions), not screen text.

import { toKhmerDigits } from "@/lib/khmer";

export const MONTHS_KH = [
  "មករា", "កុម្ភៈ", "មីនា", "មេសា", "ឧសភា", "មិថុនា", "កក្កដា", "សីហា", "កញ្ញា", "តុលា", "វិច្ឆិកា", "ធ្នូ",
] as const;

export const MONTHS_EN = [
  "January", "February", "March", "April", "May", "June",
  "July", "August", "September", "October", "November", "December",
] as const;

/** Month name (1–12) in the reader's language. */
export function monthName(month: number | null | undefined, locale: "km" | "en"): string {
  if (!month || month < 1 || month > 12) return "";
  return (locale === "km" ? MONTHS_KH : MONTHS_EN)[month - 1];
}

/** Suggested Khmer and English names for a new assessment period. */
export function suggestPeriodNames(type: string, month: number | undefined, semester: number | undefined) {
  if (type === "MONTHLY_TEST" && month) {
    return { nameKh: `ប្រឡងប្រចាំខែ${MONTHS_KH[month - 1]}`, nameEn: `${MONTHS_EN[month - 1]} monthly test` };
  }
  if (type === "SEMESTER_EXAM" && semester) {
    const kh = toKhmerDigits(String(semester));
    return { nameKh: `ប្រឡងឆមាសទី${kh}`, nameEn: `Semester ${semester} exam` };
  }
  return undefined;
}
