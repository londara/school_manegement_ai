// req: BR-037 (mention bands cover 0–100 with no gap or overlap), API-CUR-05/06

/** What is wrong with a set of bands; {@code band} is 1-based for messages. */
export type BandProblem =
  | { key: "bandsEmpty" }
  | { key: "bandsFirstMin" }
  | { key: "bandsLastMax" }
  | { key: "bandsOrder"; band: number }
  | { key: "bandsGap"; band: number }
  | { key: "bandsOverlap"; band: number };

/**
 * BR-037 규칙 점검 / Checks the BR-037 rule in the order the bands are listed:
 * first min is 0, each max equals the next band's min, the last max is 100, and min < max.
 * Returns null when the bands are valid (the server checks again).
 */
export function bandProblem(bands: { min: number; max: number }[]): BandProblem | null {
  if (bands.length === 0) return { key: "bandsEmpty" };
  if (bands[0].min !== 0) return { key: "bandsFirstMin" };
  for (let i = 0; i < bands.length; i++) {
    const { min, max } = bands[i];
    if (!(min < max)) return { key: "bandsOrder", band: i + 1 };
    const next = bands[i + 1];
    if (next && max < next.min) return { key: "bandsGap", band: i + 1 };
    if (next && max > next.min) return { key: "bandsOverlap", band: i + 1 };
  }
  if (bands[bands.length - 1].max !== 100) return { key: "bandsLastMax" };
  return null;
}
