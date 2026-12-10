// req: S3-T11, NFR-PERF-02 (sheet: p95 ≤ 200 ms, p99 ≤ 500 ms), NFR-PERF-03 (save: p95 ≤ 300 ms, p99 ≤ 800 ms),
// NFR-SCALE-02 (100,000 teachers save attendance between 7:00 and 8:00) — "morning attendance" load test.
//
// Each virtual user is one synthetic teacher (src/infra/testdata) on their own phone: it logs in once, then each
// iteration opens the sheet of one of its classes and saves it with about 5 % of students late or absent — exactly
// what the phone screen does (GET sheet, PUT with version + Idempotency-Key). Requests arrive at a fixed rate
// (constant-arrival-rate), so a slow server shows up as latency and dropped iterations, not as a slower test.
//
//   SYNTH_PASSWORD=... k6 run -e SCHOOLS=10 -e TEACHERS=3 -e RATE=5 -e DURATION=1m attendance-morning.js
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
const EXPECT_SAVES = (__ENV.EXPECT_SAVES ?? "1") !== "0"; // 0 only when no day can be edited (Sep–Oct)
const VUS = Math.min(Number(__ENV.VUS || 50), SCHOOLS * TEACHERS);   // one teacher per VU, never shared

const saved = new Counter("attendance_saved");
const skipped = new Counter("attendance_skipped");      // teacher without a class, or no school day / not editable
const loginFailed = new Counter("login_failed");         // tried again next round, like the phone

export const options = {
  scenarios: {
    morning: {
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
    "http_req_failed{phase:work}": ["rate<0.001"],                 // NFR-SCALE-01: errors < 0.1 %
    "checks{phase:work}": ["rate>0.999"],
    // A run that did no work must not pass: thresholds above have no samples when every login fails
    login_failed: ["count<1"],
    ...(EXPECT_SAVES ? { attendance_saved: ["count>0"] } : {}),
    // RA-6-04: an empty Trend reads 0 and would pass the time limits, so every judged request must have samples
    "http_reqs{name:sheet}": ["count>0"],
    ...(EXPECT_SAVES ? { "http_reqs{name:save}": ["count>0"] } : {}),
  },
  noCookiesReset: true,                     // each teacher logs in once and keeps the session, like the phone
  summaryTrendStats: ["avg", "med", "p(95)", "p(99)", "max", "count"],
};

const pad = (n, w) => String(n).padStart(w, "0");

/** The school day to take: today in Cambodia, or Saturday when today is Sunday (no holidays in synthetic data). */
export function schoolDay(now = Date.now()) {
  const d = new Date(now + 7 * 3600 * 1000);                         // Asia/Phnom_Penh is UTC+7, no summer time
  if (d.getUTCDay() === 0) d.setUTCDate(d.getUTCDate() - 1);
  return d.toISOString().slice(0, 10);
}

/** A random key in the format the backend accepts ([A-Za-z0-9-]{8,100}). */
function key() {
  let s = "";
  for (let i = 0; i < 32; i++) s += Math.floor(Math.random() * 16).toString(16);
  return `${s.slice(0, 8)}-${s.slice(8, 12)}-${s.slice(12, 16)}-${s.slice(16, 20)}-${s.slice(20)}`;
}

// Per-VU state (each VU has its own copy of this module).
const reported = {};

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
let me = null;

function headers(extra = {}) {
  // Each teacher is on their own phone: its own client address (login limits are per address).
  const vu = exec.vu.idInTest;
  const h = { "X-Forwarded-For": `10.${(vu >> 16) & 255}.${(vu >> 8) & 255}.${vu & 255}`, Accept: "application/json", ...extra };
  const xsrf = http.cookieJar().cookiesForURL(BASE)["XSRF-TOKEN"];
  if (xsrf && xsrf.length) h["X-XSRF-TOKEN"] = xsrf[0];
  return h;
}

/** Logs this VU's teacher in once and reads their classes (not measured as part of the morning work). */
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
  const home = http.get(`${BASE}/api/v1/me/teaching`, { headers: headers(), tags: { ...tags, name: "teaching" } });
  const classes = home.status === 200 ? home.json("classes").map((c) => c.classId) : [];
  return { username, classes, next: 0 };
}

export default function () {
  if (!PASSWORD) throw new Error("set SYNTH_PASSWORD");
  if (!me) me = login();
  if (!me) return;                         // login refused or busy: try again next round
  if (me.classes.length === 0) {
    skipped.add(1);
    return;
  }
  const classId = me.classes[me.next++ % me.classes.length];
  const date = schoolDay();
  const tags = { phase: "work" };

  const sheet = http.get(`${BASE}/api/v1/classes/${classId}/attendance?date=${date}`,
    { headers: headers(), tags: { ...tags, name: "sheet" } });
  if (!check(sheet, { "sheet 200": (r) => r.status === 200 }, tags)) return report("sheet", sheet);
  const body = sheet.json();
  if (!body.editable) {                    // e.g. outside the school year (September / October in CI)
    skipped.add(1);
    return;
  }
  // About 5 % of the class late or absent, like the synthetic history
  const absences = body.students.filter(() => Math.random() < 0.05).map((s) => ({
    enrollmentId: s.enrollmentId,
    status: ["LATE", "ABSENT_PERMISSION", "ABSENT_NO_PERMISSION"][Math.floor(Math.random() * 3)],
  }));
  const save = http.put(`${BASE}/api/v1/classes/${classId}/attendance?date=${date}`,
    JSON.stringify({ version: body.version, absences }),
    { headers: headers({ "Content-Type": "application/json", "Idempotency-Key": key() }), tags: { ...tags, name: "save" } });
  if (check(save, { "save 200": (r) => r.status === 200 }, tags)) saved.add(1);
  else report("save", save);
}

/** Short text summary + JSON for the sprint log. */
export function handleSummary(data) {
  const m = data.metrics;
  const trend = (name) => m[name]?.values ?? {};
  const ms = (v) => (v === undefined ? "–" : `${v.toFixed(1)} ms`);
  const sheet = trend("http_req_duration{name:sheet}");
  const save = trend("http_req_duration{name:save}");
  const failed = m["http_req_failed{phase:work}"]?.values?.rate ?? 0;
  const seconds = (data.state?.testRunDurationMs ?? 0) / 1000;
  const savedCount = m.attendance_saved?.values?.count ?? 0;
  const text = [
    `morning attendance: ${SCHOOLS} schools × ${TEACHERS} teachers, target ${RATE}/s for ${DURATION}`,
    `  sheet  p95 ${ms(sheet["p(95)"])}  p99 ${ms(sheet["p(99)"])}  max ${ms(sheet.max)}  (limit 200 / 500)`,
    `  save   p95 ${ms(save["p(95)"])}  p99 ${ms(save["p(99)"])}  max ${ms(save.max)}  (limit 300 / 800)`,
    `  saved ${savedCount} sheets in ${seconds.toFixed(0)} s = ${(savedCount / Math.max(seconds, 1)).toFixed(1)}/s; ` +
      `skipped ${m.attendance_skipped?.values?.count ?? 0}; failed logins ${m.login_failed?.values?.count ?? 0}; dropped ${m.dropped_iterations?.values?.count ?? 0}; ` +
      `errors ${(failed * 100).toFixed(2)} %`,
    `  NFR-SCALE-02 needs ~28 saves/s on average (100,000 / 3,600 s), ~85/s at a 3× peak`,
  ].join("\n");
  const out = { stdout: `${text}\n` };
  if (__ENV.SUMMARY_JSON) out[__ENV.SUMMARY_JSON] = JSON.stringify(data, null, 2);
  return out;
}
