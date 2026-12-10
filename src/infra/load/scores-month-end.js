// req: S4-T09, NFR-PERF-02 (score sheet: p95 ≤ 200 ms, p99 ≤ 500 ms), NFR-PERF-03 (save scores: p95 ≤ 300 ms,
// p99 ≤ 800 ms), NFR-SCALE-01 (errors < 0.1 %) — "month-end score entry" load test.
//
// At the end of a month every teacher types the scores of the monthly test. Each virtual user is one synthetic
// teacher (src/infra/testdata, loaded with --scores) on their own phone: it logs in once, reads its classes, the
// year's tests and each class's subjects (API-SCO-03, as the screen does), then each iteration opens one sheet
// (API-SCO-01) and saves the whole sheet with new scores, about 5 % absent (API-SCO-02, with `version` and an
// Idempotency-Key). Requests arrive at a fixed rate (constant-arrival-rate).
//
//   SYNTH_PASSWORD=... k6 run -e SCHOOLS=10 -e TEACHERS=3 -e RATE=5 -e DURATION=1m scores-month-end.js
//
// See README.md for the parameters and how to read the result.
import { check } from "k6";
import exec from "k6/execution";
import http from "k6/http";
import { Counter } from "k6/metrics";

const BASE = __ENV.BASE_URL || "http://localhost:8080";
const PASSWORD = __ENV.SYNTH_PASSWORD;
const SCHOOLS = Number(__ENV.SCHOOLS || 10);           // synthetic schools 1..SCHOOLS
const TEACHERS = Number(__ENV.TEACHERS || 3);          // teachers per school (t001..)
const RATE = Number(__ENV.RATE || 5);                  // sheet + save rounds per second
const DURATION = __ENV.DURATION || "1m";
const EXPECT_SAVES = (__ENV.EXPECT_SAVES ?? "1") !== "0"; // 0 only when no test can be edited
const VUS = Math.min(Number(__ENV.VUS || 50), SCHOOLS * TEACHERS);   // one teacher per VU, never shared
// RAMP (e.g. 60s): the rate climbs from 1/s to RATE first, so teachers join (and log in) over time as on a real
// day; without it all of them start in the first seconds and their logins land inside the full rate. The ramp is
// measured too.
const RAMP = __ENV.RAMP || "";

const saved = new Counter("scores_saved");             // sheets saved
const scoresSent = new Counter("scores_sent");         // student rows in those saves
const skipped = new Counter("scores_skipped");         // no class / test / subject, not editable, or over MAX_ROWS
const loginFailed = new Counter("login_failed");
// One save takes at most 200 rows (API-SCO-02, NFR-SCALE-04). Real classes are far smaller; in CI only class 7A of the
// schools used by E2E 6 is bigger (300 imported students), and such a sheet is skipped, not sent to fail.
const MAX_ROWS = 200;

export const options = {
  scenarios: {
    monthEnd: RAMP ? {
      executor: "ramping-arrival-rate",
      startRate: 1,
      timeUnit: "1s",
      stages: [{ target: RATE, duration: RAMP }, { target: RATE, duration: DURATION }],
      preAllocatedVUs: VUS,
      maxVUs: VUS,
    } : {
      executor: "constant-arrival-rate",
      rate: RATE,
      timeUnit: "1s",
      duration: DURATION,
      preAllocatedVUs: VUS,
      maxVUs: VUS,
    },
  },
  thresholds: {
    "http_req_duration{name:sheet}": ["p(95)<200", "p(99)<500"],   // NFR-PERF-02
    "http_req_duration{name:save}": ["p(95)<300", "p(99)<800"],    // NFR-PERF-03
    "http_req_failed{phase:work}": ["rate<0.001"],                 // NFR-SCALE-01
    "checks{phase:work}": ["rate>0.999"],
    "http_req_duration{name:overview}": ["max>=0"],               // shown, not judged (opened once per class)
    // A run that did no work must not pass: the thresholds above have no samples when every login fails
    login_failed: ["count<1"],
    ...(EXPECT_SAVES ? { scores_saved: ["count>0"] } : {}),
    // RA-6-04: an empty Trend reads 0 and would pass the time limits, so every judged request must have samples
    "http_reqs{name:sheet}": ["count>0"],
    ...(EXPECT_SAVES ? { "http_reqs{name:save}": ["count>0"] } : {}),
  },
  noCookiesReset: true,
  summaryTrendStats: ["avg", "med", "p(95)", "p(99)", "max", "count"],
};

const pad = (n, w) => String(n).padStart(w, "0");

/** A random key in the format the backend accepts ([A-Za-z0-9-]{8,100}). */
function key() {
  let s = "";
  for (let i = 0; i < 32; i++) s += Math.floor(Math.random() * 16).toString(16);
  return `${s.slice(0, 8)}-${s.slice(8, 12)}-${s.slice(12, 16)}-${s.slice(16, 20)}-${s.slice(20)}`;
}

/**
 * New scores for a sheet: every student, about 5 % absent, the rest between 30 % and 100 % of the max in quarter
 * points (valid for any decimals setting ≥ 2; whole numbers when the sheet allows no decimals).
 */
export function scoresFor(students, maxScore, decimals, random = Math.random) {
  const step = decimals >= 2 ? 4 : decimals === 1 ? 2 : 1;
  return students.map((s) => (random() < 0.05
    ? { enrollmentId: s.enrollmentId, score: null, isAbsent: true }
    : { enrollmentId: s.enrollmentId, score: Math.round(maxScore * (0.3 + 0.7 * random()) * step) / step, isAbsent: false }));
}

// Per-VU state (each VU has its own copy of this module).
const reported = {};
let me = null;

/** Prints the first failure of each kind per VU, so a failed run shows why (status + error code). */
function report(name, res, who = me?.username) {
  let code = "";
  try { code = res.json("code") ?? ""; } catch { /* not JSON */ }
  const what = `${name} ${res.status} ${code}`;
  if (!reported[what]) {
    reported[what] = true;
    console.warn(`${who ?? "?"}: ${what}`);
  }
}

function headers(extra = {}) {
  // Each teacher is on their own phone: its own client address (login limits are per address).
  const vu = exec.vu.idInTest;
  const h = { "X-Forwarded-For": `10.${(vu >> 16) & 255}.${(vu >> 8) & 255}.${vu & 255}`, Accept: "application/json", ...extra };
  const xsrf = http.cookieJar().cookiesForURL(BASE)["XSRF-TOKEN"];
  if (xsrf && xsrf.length) h["X-XSRF-TOKEN"] = xsrf[0];
  return h;
}

/**
 * Logs this VU's teacher in once and builds its list of sheets (class × test × subject), as the screens do:
 * teaching home, the tests of the year for the school (not locked), each class's subjects. Not measured as work.
 */
function login() {
  const vu = exec.vu.idInTest - 1;
  const school = (vu % SCHOOLS) + 1;
  const teacher = Math.floor(vu / SCHOOLS) + 1;
  const username = `syn.s${pad(school, 5)}.t${pad(teacher, 3)}`;
  const tags = { phase: "login" };
  http.get(`${BASE}/api/v1/auth/csrf`, { headers: headers(), tags: { ...tags, name: "csrf" } });
  const res = http.post(`${BASE}/api/v1/auth/login`, JSON.stringify({ username, password: PASSWORD }),
    { headers: headers({ "Content-Type": "application/json" }), tags: { ...tags, name: "login" } });
  if (!check(res, { "login ok": (r) => r.status === 200 }, tags)) {
    loginFailed.add(1);
    report("login", res, username);
    return null;
  }
  const sheets = [];
  const home = http.get(`${BASE}/api/v1/me/teaching`, { headers: headers(), tags: { ...tags, name: "teaching" } });
  if (home.status !== 200) return { username, sheets };
  const year = home.json("academicYearId");
  const classes = home.json("classes");
  if (!year || classes.length === 0) return { username, sheets };
  const periods = http.get(`${BASE}/api/v1/academic-years/${year}/assessment-periods?schoolId=${classes[0].schoolId}`,
    { headers: headers(), tags: { ...tags, name: "periods" } });
  const open = periods.status === 200 ? periods.json().filter((p) => !p.locked).map((p) => p.id) : [];
  for (const c of classes) {
    for (const periodId of open) {
      const overview = http.get(`${BASE}/api/v1/classes/${c.classId}/scores/overview?assessmentPeriodId=${periodId}`,
        { headers: headers(), tags: { ...tags, name: "overview" } });
      if (overview.status !== 200) continue;
      for (const s of overview.json("subjects")) sheets.push({ classId: c.classId, periodId, subjectId: s.subjectId });
    }
  }
  return { username, sheets, next: Math.floor(Math.random() * Math.max(sheets.length, 1)) };
}

export default function () {
  if (!PASSWORD) throw new Error("set SYNTH_PASSWORD");
  if (!me) me = login();
  if (!me) return;                         // login refused or busy: try again next round
  if (me.sheets.length === 0) {
    skipped.add(1);
    return;
  }
  const { classId, periodId, subjectId } = me.sheets[me.next++ % me.sheets.length];
  const url = `${BASE}/api/v1/classes/${classId}/scores?assessmentPeriodId=${periodId}&subjectId=${subjectId}`;
  const tags = { phase: "work" };

  const sheet = http.get(url, { headers: headers(), tags: { ...tags, name: "sheet" } });
  if (!check(sheet, { "sheet 200": (r) => r.status === 200 }, tags)) return report("sheet", sheet);
  const body = sheet.json();
  if (!body.editable || body.students.length === 0 || body.students.length > MAX_ROWS) {
    skipped.add(1);
    return;
  }
  const scores = scoresFor(body.students, body.maxScore, body.decimals);
  const save = http.put(url, JSON.stringify({ version: body.version, scores }),
    { headers: headers({ "Content-Type": "application/json", "Idempotency-Key": key() }), tags: { ...tags, name: "save" } });
  if (check(save, { "save 200": (r) => r.status === 200 }, tags)) {
    saved.add(1);
    scoresSent.add(scores.length);
  } else {
    report("save", save);
  }
}

/** Short text summary + JSON for the sprint log. */
export function handleSummary(data) {
  const m = data.metrics;
  const trend = (name) => m[name]?.values ?? {};
  const ms = (v) => (v === undefined ? "–" : `${v.toFixed(1)} ms`);
  const sheet = trend("http_req_duration{name:sheet}");
  const save = trend("http_req_duration{name:save}");
  const overview = trend("http_req_duration{name:overview}");
  const failed = m["http_req_failed{phase:work}"]?.values?.rate ?? 0;
  const seconds = (data.state?.testRunDurationMs ?? 0) / 1000;
  const savedCount = m.scores_saved?.values?.count ?? 0;
  const text = [
    `month-end score entry: ${SCHOOLS} schools × ${TEACHERS} teachers, target ${RATE}/s for ${DURATION}` +
      (RAMP ? ` after a ${RAMP} ramp` : ""),
    `  overview p95 ${ms(overview["p(95)"])}  p99 ${ms(overview["p(99)"])}  max ${ms(overview.max)}  (opening a class; not judged)`,
    `  sheet  p95 ${ms(sheet["p(95)"])}  p99 ${ms(sheet["p(99)"])}  max ${ms(sheet.max)}  (limit 200 / 500)`,
    `  save   p95 ${ms(save["p(95)"])}  p99 ${ms(save["p(99)"])}  max ${ms(save.max)}  (limit 300 / 800)`,
    `  saved ${savedCount} sheets (${m.scores_sent?.values?.count ?? 0} scores) in ${seconds.toFixed(0)} s = ` +
      `${(savedCount / Math.max(seconds, 1)).toFixed(1)}/s; skipped ${m.scores_skipped?.values?.count ?? 0}; ` +
      `failed logins ${m.login_failed?.values?.count ?? 0}; dropped ${m.dropped_iterations?.values?.count ?? 0}; ` +
      `errors ${(failed * 100).toFixed(2)} %`,
  ].join("\n");
  const out = { stdout: `${text}\n` };
  if (__ENV.SUMMARY_JSON) out[__ENV.SUMMARY_JSON] = JSON.stringify(data, null, 2);
  return out;
}
