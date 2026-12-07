// req: NFR-USE-01 — every text exists in Khmer and English.
import { describe, expect, it } from "vitest";
import { MESSAGES } from "./index";

function keys(value: unknown, prefix = ""): string[] {
  if (typeof value !== "object" || value === null) return [prefix];
  return Object.entries(value).flatMap(([k, v]) => keys(v, prefix ? `${prefix}.${k}` : k));
}

describe("messages", () => {
  it("Khmer and English have the same keys", () => {
    expect(keys(MESSAGES.km).sort()).toEqual(keys(MESSAGES.en).sort());
  });

  it("no text is empty", () => {
    for (const lang of [MESSAGES.km, MESSAGES.en]) {
      const empty = keys(lang).filter((k) => {
        const v = k.split(".").reduce<unknown>((o, p) => (o as Record<string, unknown>)?.[p], lang);
        return typeof v === "string" && v.trim() === "";
      });
      expect(empty).toEqual([]);
    }
  });
});
