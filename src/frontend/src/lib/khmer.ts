// req: NFR-USE-05, AMB-008 — Khmer screens show numbers with Khmer digits (០–៩); input accepts both.
export type Locale = "km" | "en";

const KHMER_ZERO = 0x17e0;

/** Replaces every Western digit with the Khmer digit (0 → ០ … 9 → ៩). */
export function toKhmerDigits(text: string): string {
  return text.replace(/[0-9]/g, (d) => String.fromCharCode(KHMER_ZERO + Number(d)));
}

/** Replaces every Khmer digit with the Western digit — used to normalise user input. */
export function toWesternDigits(text: string): string {
  return text.replace(/[០-៩]/g, (d) => String(d.charCodeAt(0) - KHMER_ZERO));
}

/** Formats a number for display: Khmer digits in Khmer, Western digits in English. */
export function formatNumber(value: number | string, locale: Locale): string {
  const plain = String(value);
  return locale === "km" ? toKhmerDigits(plain) : plain;
}

/** Formats a date as day / month / year in the reader's digits. */
export function formatDate(value: string | Date | null | undefined, locale: Locale): string {
  if (!value) return "";
  const d = typeof value === "string" ? new Date(value) : value;
  if (Number.isNaN(d.getTime())) return "";
  const pad = (n: number) => String(n).padStart(2, "0");
  return formatNumber(`${pad(d.getDate())}/${pad(d.getMonth() + 1)}/${d.getFullYear()}`, locale);
}
