// req: NFR-USE-05, AMB-008
import { describe, expect, it } from "vitest";
import { formatDate, formatNumber, toKhmerDigits, toWesternDigits } from "./khmer";
import { changed, clean } from "./form-values";

describe("Khmer digits", () => {
  it("turns every Western digit into a Khmer digit and back", () => {
    expect(toKhmerDigits("0123456789")).toBe("០១២៣៤៥៦៧៨៩");
    expect(toWesternDigits("០១២៣៤៥៦៧៨៩")).toBe("0123456789");
    expect(toKhmerDigits("Grade 12-A")).toBe("Grade ១២-A");
  });

  it("formats numbers in the reader's digits", () => {
    expect(formatNumber(2026, "km")).toBe("២០២៦");
    expect(formatNumber(2026, "en")).toBe("2026");
    expect(formatNumber("012 345", "km")).toBe("០១២ ៣៤៥");
  });

  it("formats dates as dd/mm/yyyy and ignores bad values", () => {
    const d = new Date(2026, 0, 5);
    expect(formatDate(d, "en")).toBe("05/01/2026");
    expect(formatDate(d, "km")).toBe("០៥/០១/២០២៦");
    expect(formatDate(null, "km")).toBe("");
    expect(formatDate("not a date", "en")).toBe("");
  });
});

describe("form values", () => {
  it("cleans input: trims, Western digits, empty becomes undefined", () => {
    expect(clean("  ០១២ ៣៤៥ ៦៧៨ ")).toBe("012 345 678");
    expect(clean("   ")).toBeUndefined();
    expect(clean(null)).toBeUndefined();
    expect(clean(undefined)).toBeUndefined();
  });

  it("keeps only changed, defined values for PATCH", () => {
    const next: Record<string, string | undefined> = { a: "x", b: "y", c: undefined };
    expect(changed(next, { a: "x", b: "z", c: "q" })).toEqual({ b: "y" });
    expect(changed({ a: 1 }, {})).toEqual({ a: 1 });
  });
});
