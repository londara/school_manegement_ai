// req: S7-T13 (PM 2026-12-10: no official sheet yet, "please generate"), FR-RES-001, BR-035..037, AMB-003
//
// Writes SYNTHETIC known-answer score sheets for KnownAnswerSheetTest (backend). They are NOT official ministry
// documents: the scores are made up, the subjects follow EXT-001-like maxima (10 in primary, 50 in secondary), and
// the mention bands are PROVISIONAL until EXT-002 arrives. What they check is the arithmetic of FR-RES-001:
// coefficients, absent = 0 (or left out), 2 decimals rounded half up, ties 1, 2, 2, 4 (or dense), mention from the
// percent.
//
// The expected figures are worked out here with exact fractions (BigInt numerator / denominator) and rounded half
// up once, at the end. This shares no code with the Java ResultCalculator, so the test compares two independent
// calculations. Each case.properties also shows a few rows worked by hand.
//
// Usage: node known-answers.mjs <out dir>   (writes <out dir>/<case>/{case.properties,subjects.csv,mentions.csv,sheet.csv})
import { mkdirSync, writeFileSync } from "node:fs";
import { join } from "node:path";

// ------------------------------------------------------------------------------------------- exact arithmetic

/** A decimal string ("37.25", "8") as a fraction of hundredths. */
const hundredths = (s) => {
  const [i, f = ""] = String(s).split(".");
  if (f.length > 2) throw new Error(`more than 2 decimals: ${s}`);
  return BigInt(i) * 100n + BigInt((f + "00").slice(0, 2));
};

/** p / q rounded half up to 2 decimals, as a string with 2 decimals (p, q ≥ 0). */
export function round2(p, q) {
  const scaled = p * 100n;
  let whole = scaled / q;
  if ((scaled % q) * 2n >= q) whole += 1n;
  const s = whole.toString().padStart(3, "0");
  return `${s.slice(0, -2)}.${s.slice(-2)}`;
}

/**
 * One student's figures for one test.
 * total = Σ score × coefficient; average = total ÷ Σ coefficients; percent = total × 100 ÷ Σ max × coefficient,
 * over the counted subjects. Absent: 0 when absentAsZero, else the subject is left out for that student.
 */
export function figures(subjects, marks, absentAsZero) {
  let total = 0n; // hundredths
  let coefficients = 0n;
  let maximum = 0n; // hundredths
  for (const s of subjects.filter((x) => x.counted)) {
    const m = marks[s.code];
    if (m === "A" && !absentAsZero) continue;
    const score = m === "A" ? 0n : hundredths(m);
    total += score * BigInt(s.coefficient);
    coefficients += BigInt(s.coefficient);
    maximum += hundredths(s.max) * BigInt(s.coefficient);
  }
  return {
    total: round2(total, 100n),
    average: round2(total, coefficients * 100n),
    percent: round2(total * 100n, maximum),
  };
}

/** Ranks by the rounded average: SKIP = 1, 2, 2, 4; DENSE = 1, 2, 2, 3. */
export function ranks(rows, ties) {
  const sorted = [...rows].sort((a, b) => Number(hundredths(b.average) - hundredths(a.average)));
  const rankOf = new Map();
  let distinct = 0;
  sorted.forEach((r, i) => {
    if (!rankOf.has(r.average)) {
      distinct += 1;
      rankOf.set(r.average, ties === "SKIP" ? i + 1 : distinct);
    }
  });
  return rows.map((r) => rankOf.get(r.average));
}

/** The band whose lowest percent is the highest one not above the (rounded) percent. */
export function mention(percent, bands) {
  const p = hundredths(percent);
  return bands.filter((b) => hundredths(b.min) <= p).sort((a, b) => Number(hundredths(b.min) - hundredths(a.min)))[0].name;
}

// ------------------------------------------------------------------------------------------- the cases

/** Provisional mention bands (% of the maximum) until EXT-002: 0–100 with no gaps (BR-037). */
const BANDS = [
  { min: "0", max: "49.99", name: "ខ្សោយ" },
  { min: "50", max: "64.99", name: "មធ្យម" },
  { min: "65", max: "79.99", name: "ល្អបង្គួរ" },
  { min: "80", max: "89.99", name: "ល្អ" },
  { min: "90", max: "100", name: "ល្អណាស់" },
];

const PRIMARY = [
  { code: "KHM", name: "ភាសាខ្មែរ", max: "10", coefficient: 2, counted: true },
  { code: "MATH", name: "គណិតវិទ្យា", max: "10", coefficient: 2, counted: true },
  { code: "SCI", name: "វិទ្យាសាស្ត្រ", max: "10", coefficient: 1, counted: true },
  { code: "SOC", name: "សិក្សាសង្គម", max: "10", coefficient: 1, counted: true },
  { code: "PE", name: "អប់រំកាយ", max: "10", coefficient: 1, counted: false },
];

const SECONDARY = [
  { code: "KHM", name: "ភាសាខ្មែរ", max: "50", coefficient: 2, counted: true },
  { code: "MATH", name: "គណិតវិទ្យា", max: "50", coefficient: 2, counted: true },
  { code: "PHY", name: "រូបវិទ្យា", max: "50", coefficient: 1, counted: true },
  { code: "CHE", name: "គីមីវិទ្យា", max: "50", coefficient: 1, counted: true },
  { code: "BIO", name: "ជីវវិទ្យា", max: "50", coefficient: 1, counted: true },
  { code: "HIS", name: "ប្រវត្តិវិទ្យា", max: "50", coefficient: 1, counted: true },
  { code: "ENG", name: "ភាសាអង់គ្លេស", max: "50", coefficient: 1, counted: true },
  { code: "PE", name: "អប់រំកាយ", max: "50", coefficient: 1, counted: false },
];

export const CASES = [
  {
    folder: "synthetic-primary-grade4-december",
    description: "SYNTHETIC (not official): grade 4, December test, max 10, Khmer and maths x2, PE not counted; "
      + "a tie, an absence, a half-up rounding at the 3rd decimal, a percent exactly on a band boundary",
    absentAsZero: true,
    ties: "SKIP",
    subjects: PRIMARY,
    // KHM, MATH, SCI, SOC, PE
    students: [
      ["S01", "9", "8.5", "9", "8", "10"],
      ["S02", "7", "7.25", "7.5", "6.75", "9"], // 14 + 14.5 + 7.5 + 6.75 = 42.75 → 7.125 → 7.13 (half up), 71.25 %
      ["S03", "9", "8.5", "8", "9", "7"], // same total as S01 (52) → both rank 2 behind S07; S02 is then 4 (skip)
      ["S04", "5", "5", "5", "5", "6"], // percent exactly 50.00 → មធ្យម (lower bound included)
      ["S05", "6", "A", "7", "6.5", "8"], // absent in maths → 0
      ["S06", "4.5", "4.75", "5", "5.25", "5"],
      ["S07", "10", "9.75", "9.5", "9.25", "10"],
      ["S08", "3", "2.5", "4", "3.5", "A"], // PE absent does not matter (not counted)
    ],
  },
  {
    folder: "synthetic-secondary-grade8-semester1-exam",
    description: "SYNTHETIC (not official): grade 8, semester 1 exam, max 50, Khmer and maths x2, PE not counted; "
      + "a four-way tie, two absences counted as 0, quarter-point scores, repeating decimals",
    absentAsZero: true,
    ties: "SKIP",
    subjects: SECONDARY,
    // KHM, MATH, PHY, CHE, BIO, HIS, ENG, PE
    students: [
      ["S01", "42", "38.5", "40", "35", "44", "39", "41", "45"],
      ["S02", "30", "28.75", "33.25", "29", "31", "35", "27.5", "40"],
      ["S03", "40", "40", "40", "40", "40", "40", "40", "30"], // average 40.00
      ["S04", "45", "35", "40", "40", "40", "40", "40", "50"], // total 360 → average 40.00 (tie)
      ["S05", "35", "45", "38", "42", "40", "40", "40", "20"], // total 360 → average 40.00 (tie)
      ["S06", "25", "A", "30", "28", "26", "33", "29", "35"], // maths absent → 0
      ["S07", "49.75", "50", "48.5", "47.25", "49", "48", "46.5", "50"],
      ["S08", "20", "18.25", "22", "19.5", "24", "21", "17.75", "A"],
      ["S09", "38", "41.5", "36", "39", "A", "37", "40", "44"], // biology absent → 0
      ["S10", "33.33", "34.67", "35", "36", "31", "32", "30", "38"], // 2-decimal scores, repeating ninths
    ],
  },
  {
    folder: "synthetic-secondary-grade8-settings-dense-absent-left-out",
    description: "SYNTHETIC (not official): the other settings — an absent subject is left out of that student's "
      + "average (not 0) and ties are dense (1, 2, 2, 3)",
    absentAsZero: false,
    ties: "DENSE",
    subjects: SECONDARY,
    students: [
      ["S01", "40", "40", "40", "40", "40", "40", "40", "40"],
      ["S02", "40", "A", "40", "40", "40", "40", "40", "40"], // maths left out → average still 40.00 (tie with S01)
      ["S03", "45", "45", "44", "44", "44", "44", "44", "30"], // 90 + 90 + 220 = 400 / 9 = 44.444… → 44.44, rank 1
      ["S04", "20", "25", "A", "A", "30", "35", "40", "10"], // physics and chemistry left out
      ["S05", "38", "39", "37", "36", "35", "34", "33", "50"], // dense: next rank after the tie is 3
    ],
  },
];

/** The rows of one case with the expected figures. */
export function expected(c) {
  const rows = c.students.map(([student, ...scores]) => {
    const marks = Object.fromEntries(c.subjects.map((s, i) => [s.code, scores[i]]));
    return { student, scores, ...figures(c.subjects, marks, c.absentAsZero) };
  });
  const r = ranks(rows, c.ties);
  return rows.map((row, i) => ({ ...row, rank: r[i], mention: mention(row.percent, BANDS) }));
}

export function write(dir, c) {
  const folder = join(dir, c.folder);
  mkdirSync(folder, { recursive: true });
  const rows = expected(c);
  const worked = rows.slice(0, 3).map((r) => `#   ${r.student}: total ${r.total}, average ${r.average}, percent `
    + `${r.percent}, rank ${r.rank}, ${r.mention}`).join("\n");
  writeFileSync(join(folder, "case.properties"), [
    "# SYNTHETIC KNOWN-ANSWER SHEET, NOT AN OFFICIAL MINISTRY DOCUMENT (S7-T13, PM 2026-12-10).",
    "# Made by src/infra/testdata/known-answers.mjs with exact fractions, independent of the Java calculator.",
    "# Mention bands are provisional until EXT-002; maxima and coefficients are EXT-001-like, not official.",
    "# First rows worked out:",
    worked,
    `description=${c.description}`,
    "decimals=2",
    `absent_as_zero=${c.absentAsZero}`,
    `ties=${c.ties}`,
    "",
  ].join("\n"));
  writeFileSync(join(folder, "subjects.csv"), ["code,name,max,coefficient,counted",
    ...c.subjects.map((s) => `${s.code},${s.name},${s.max},${s.coefficient},${s.counted}`), ""].join("\n"));
  writeFileSync(join(folder, "mentions.csv"), ["min_percent,max_percent,mention",
    ...BANDS.map((b) => `${b.min},${b.max},${b.name}`), ""].join("\n"));
  writeFileSync(join(folder, "sheet.csv"), [
    ["student", ...c.subjects.map((s) => s.code), "total", "average", "percent", "rank", "mention"].join(","),
    ...rows.map((r) => [r.student, ...r.scores, r.total, r.average, r.percent, r.rank, r.mention].join(",")),
    "",
  ].join("\n"));
}

if (process.argv[1] && process.argv[1].endsWith("known-answers.mjs")) {
  const dir = process.argv[2];
  if (!dir) {
    console.error("usage: node known-answers.mjs <out dir>");
    process.exit(2);
  }
  for (const c of CASES) write(dir, c);
  console.log(`wrote ${CASES.length} synthetic known-answer sheets to ${dir}`);
}
