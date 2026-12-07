// req: NFR-USE-05, AMB-008 — inputs accept Khmer or Western digits; the API always gets Western digits.
import { toWesternDigits } from "./khmer";

/** Trimmed text with Khmer digits turned into Western ones; empty text becomes undefined. */
export function clean(value: string | undefined | null): string | undefined {
  if (value === undefined || value === null) return undefined;
  const text = toWesternDigits(value).trim();
  return text === "" ? undefined : text;
}

/** Only the entries whose value differs from the original (for PATCH: unchanged = not sent). */
export function changed<T extends Record<string, unknown>>(next: T, original: Partial<T>): Partial<T> {
  const out: Partial<T> = {};
  for (const [k, v] of Object.entries(next) as [keyof T, T[keyof T]][]) {
    if (v !== undefined && v !== original[k]) out[k] = v;
  }
  return out;
}

/**
 * PATCH value for an optional text field that may be cleared: the new text, {@code ""} when the user emptied a
 * field that had a value (the server turns blank into "no value"), or undefined when nothing changed.
 */
export function textPatch(next: string | undefined, original: string | null | undefined): string | undefined {
  const value = clean(next);
  const before = original ?? undefined;
  if (value === before) return undefined;
  return value ?? (before !== undefined ? "" : undefined);
}
