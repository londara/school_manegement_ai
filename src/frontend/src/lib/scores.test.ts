// req: S4-T06, BR-031 (0..max), PM 2026-12-08 (2 decimals), NFR-USE-05 (Khmer digits), NFR-USE-03 (retry with the
// same Idempotency-Key)
import { describe, expect, it, vi } from "vitest";
import { json, routeFetch } from "@/test/render";
import { parseScore, rowOf, saveScores, scoreText } from "./scores";

describe("parseScore", () => {
  it("reads Western and Khmer digits, with . or , as the decimal mark", () => {
    expect(parseScore("12.5", 50, 2)).toEqual({ kind: "ok", value: 12.5 });
    expect(parseScore("១២.៥", 50, 2)).toEqual({ kind: "ok", value: 12.5 });
    expect(parseScore(" 7,25 ", 50, 2)).toEqual({ kind: "ok", value: 7.25 });
    expect(parseScore("0", 50, 2)).toEqual({ kind: "ok", value: 0 });
    expect(parseScore("50", 50, 2)).toEqual({ kind: "ok", value: 50 });
    expect(parseScore(".5", 10, 2)).toEqual({ kind: "ok", value: 0.5 });
    expect(parseScore("8.", 10, 2)).toEqual({ kind: "ok", value: 8 });
  });

  it("treats an empty field as no score yet", () => {
    expect(parseScore("", 50, 2)).toEqual({ kind: "empty" });
    expect(parseScore("   ", 50, 2)).toEqual({ kind: "empty" });
  });

  it("refuses letters, negative numbers, more than the max and too many decimals", () => {
    expect(parseScore("abc", 50, 2)).toEqual({ kind: "bad", problem: "format" });
    expect(parseScore("-1", 50, 2)).toEqual({ kind: "bad", problem: "format" });
    expect(parseScore("1.2.3", 50, 2)).toEqual({ kind: "bad", problem: "format" });
    expect(parseScore("50.01", 50, 2)).toEqual({ kind: "bad", problem: "max" });
    expect(parseScore("51", 50, 2)).toEqual({ kind: "bad", problem: "max" });
    expect(parseScore("7.125", 50, 2)).toEqual({ kind: "bad", problem: "decimals" });
    // trailing zeros are not decimals
    expect(parseScore("7.500", 50, 2)).toEqual({ kind: "ok", value: 7.5 });
    expect(parseScore("7.5", 10, 0)).toEqual({ kind: "bad", problem: "decimals" });
  });
});

describe("score helpers", () => {
  it("writes scores in the reader's digits", () => {
    expect(scoreText(12.5, "km")).toBe("១២.៥");
    expect(scoreText(12.5, "en")).toBe("12.5");
    expect(scoreText(null, "km")).toBe("");
  });

  it("finds the row of a server field problem", () => {
    expect(rowOf("scores[3].score")).toBe(3);
    expect(rowOf("scores[12].enrollmentId")).toBe(12);
    expect(rowOf("version")).toBe(-1);
  });
});

describe("saveScores", () => {
  const keyOf = (call: unknown[]) => ((call[1] as RequestInit).headers as Record<string, string>)["Idempotency-Key"];
  const body = { version: 2, scores: [{ enrollmentId: "1", score: 7.5, isAbsent: false }] };

  it("tries again with the same key on a dropped connection or a server error", async () => {
    let calls = 0;
    const fetch = routeFetch([
      ["GET", "/api/v1/auth/csrf", () => json(200, { token: "t" })],
      ["PUT", "/api/v1/classes/50/scores", () => {
        calls++;
        if (calls === 1) throw new TypeError("Failed to fetch");
        if (calls === 2) return json(409, { code: "REQUEST_IN_PROGRESS", detail: "busy" });
        return json(200, { classId: "50" });
      }],
    ]);
    const pause = vi.fn(async () => {});
    await expect(saveScores("50", "7", "3", body, "key-1", { pause })).resolves.toEqual({ classId: "50" });
    const puts = fetch.mock.calls.filter((c) => (c[1] as RequestInit).method === "PUT");
    expect(puts.map(keyOf)).toEqual(["key-1", "key-1", "key-1"]);
    expect(String(puts[0][0])).toBe("/api/v1/classes/50/scores?assessmentPeriodId=7&subjectId=3");
    expect(JSON.parse(String((puts[0][1] as RequestInit).body))).toEqual(body);
    expect(pause.mock.calls.map((c) => (c as unknown[])[0])).toEqual([1000, 2000]);
  });

  it("does not try again when the server refuses the scores", async () => {
    let calls = 0;
    routeFetch([
      ["GET", "/api/v1/auth/csrf", () => json(200, { token: "t" })],
      ["PUT", "/api/v1/classes/50/scores", () => {
        calls++;
        return json(422, { code: "SCORE_OUT_OF_RANGE", detail: "Score must not be more than 50." });
      }],
    ]);
    await expect(saveScores("50", "7", "3", body, "key-2", { pause: async () => {} }))
      .rejects.toMatchObject({ code: "SCORE_OUT_OF_RANGE" });
    expect(calls).toBe(1);
  });

  it("gives up after the last attempt", async () => {
    routeFetch([
      ["GET", "/api/v1/auth/csrf", () => json(200, { token: "t" })],
      ["PUT", "/api/v1/classes/50/scores", () => json(503, { code: "INTERNAL_ERROR", detail: "down" })],
    ]);
    await expect(saveScores("50", "7", "3", body, "key-3", { attempts: 2, pause: async () => {} }))
      .rejects.toMatchObject({ status: 503 });
  });
});
