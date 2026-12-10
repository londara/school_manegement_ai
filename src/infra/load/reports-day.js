// req: S7-T12, NFR-PERF-02 (reads: p95 ≤ 200 ms, p99 ≤ 500 ms), NFR-PERF-03 (writes: p95 ≤ 300 ms, p99 ≤ 800 ms),
// NFR-SCALE-01 (errors < 0.1 %), FR-RPT-001..005 (dashboards from the nightly summary), FR-TRF-003 / BR-002 (a transfer
// is accepted once) — "report day" load test.
//
// Three parts:
//  1. setup(), with REFRESH=1 (default): as the super admin, queue the nightly summary refresh and time it. The job
//     goes over every active school one at a time, so its time per school, times 10,000, says whether the night
//     run ends before 06:00 (it starts at 01:00: 5 hours). Needs ADMIN_USERNAME / ADMIN_PASSWORD.
//  2. "officers": province and district officers, directors and (with the admin) the ministry open their dashboard
//     and a page of the enrollment or dropout report, all at once, as on the day reports are due. Every read comes
//     from the summary table, so the time must not depend on how many schools there are: run it once on 10,000
//     schools loaded with --summary (REFRESH=0, see README).
//  3. "transfers" (PAIRS > 0): setup asks for TRANSFERS transfers from school A to school B per pair; then B's
//     director and B's admin both accept every one of them at the same moment. Exactly one of the two may win each
//     time (the other gets 409), and each student must end up in B's class once.
//
//   SYNTH_PASSWORD=... ADMIN_PASSWORD=... k6 run -e SCHOOLS=100 -e RATE=50 -e DURATION=2m reports-day.js
//
// See README.md for the parameters and how to read the result.
import { check, sleep } from "k6";
import exec from "k6/execution";
import http from "k6/http";
import { Counter, Trend } from "k6/metrics";

const BASE = __ENV.BASE_URL || "http://localhost:8080";
const PASSWORD = __ENV.SYNTH_PASSWORD;
const ADMIN_USERNAME = __ENV.ADMIN_USERNAME || "";
const ADMIN_PASSWORD = __ENV.ADMIN_PASSWORD || "";
const SCHOOLS = Number(__ENV.SCHOOLS || 10);           // synthetic schools 1..SCHOOLS
const DISTRICTS = Number(__ENV.DISTRICTS || 1);        // district officers per province (synthetic codes PP90..)
const RATE = Number(__ENV.RATE || 10);                 // dashboard + report rounds per second
const DURATION = __ENV.DURATION || "1m";
const REFRESH = (__ENV.REFRESH ?? "1") !== "0";        // time a refresh in setup (needs the admin)
const PAIRS = Number(__ENV.PAIRS ?? 2);                // school pairs for the transfer race (last schools)
const TRANSFERS = Number(__ENV.TRANSFERS || 5);        // transfers per pair
const JOB_WAIT_S = Number(__ENV.JOB_WAIT_S || 3600);   // longest wait for the refresh
const TARGET_SCHOOLS = 10_000;                         // NFR-SCALE: the nation
const NIGHT_HOURS = 5;                                 // 01:00 → 06:00 Cambodia time

const pad = (n, w) => String(n).padStart(w, "0");
const hasAdmin = !!(ADMIN_USERNAME && ADMIN_PASSWORD);
/**
 * Transfer pairs from the last schools down: B and A = B − 3, which is the same kind of school (the generator
 * cycles primary, lower secondary, high school), so B has a class of every grade A has.
 */
const PAIR_LIST = (() => {
  const list = [];
  for (let k = 0; k < PAIRS; k++) {
    const b = SCHOOLS - (k % 3) - 6 * Math.floor(k / 3);
    if (b - 3 < 1) break;
    list.push({ a: b - 3, b });
  }
  return list;
})();
const transferSchools = PAIR_LIST.length * 2;
const inTransfer = new Set(PAIR_LIST.flatMap((p) => [p.a, p.b]));

/** The reading accounts, each used by one VU only: the ministry (admin), province and district officers, directors. */
const READERS = (() => {
  const list = [];
  if (hasAdmin) list.push({ username: ADMIN_USERNAME, password: ADMIN_PASSWORD, level: "NATIONAL" });
  for (let p = 1; p <= Math.min(25, SCHOOLS); p++) {
    list.push({ username: `syn.p${pad(p, 2)}.officer`, password: PASSWORD, level: "PROVINCE" });
    // district d of province p has school p + 25 d (generator, lib.mjs)
    for (let d = 0; d < DISTRICTS && p + 25 * d <= SCHOOLS; d++) {
      list.push({ username: `syn.d${pad(p, 2)}${90 + d}.officer`, password: PASSWORD, level: "DISTRICT" });
    }
  }
  // the directors of the transfer schools race in their own scenario
  for (let s = 1; s <= SCHOOLS; s++) {
    if (!inTransfer.has(s)) list.push({ username: `syn.s${pad(s, 5)}.director`, password: PASSWORD, level: "SCHOOL" });
  }
  return list;
})();
const VUS = Math.min(Number(__ENV.VUS || 100), READERS.length);
const levels = new Set(READERS.slice(0, VUS).map((r) => r.level));

const loginFailed = new Counter("login_failed");
const emptyArea = new Counter("empty_area");                 // a dashboard without rows / data: nothing was read
const accepted = new Counter("transfer_accepted");
const lost = new Counter("transfer_lost_race");              // the expected 409 of the slower of the two
const wrong = new Counter("transfer_wrong");                 // a double, a missing student or an unexpected answer
const refreshSeconds = new Trend("refresh_seconds");
const refreshPerSchool = new Trend("refresh_ms_per_school");
const refreshNational = new Trend("refresh_10k_hours");

const DASHBOARD = { NATIONAL: "national_dashboard", PROVINCE: "province_dashboard", DISTRICT: "district_dashboard", SCHOOL: "school_dashboard" };
const thresholds = {
  "http_req_duration{name:enrollment}": ["p(95)<200", "p(99)<500"],    // NFR-PERF-02
  "http_req_duration{name:dropouts}": ["p(95)<200", "p(99)<500"],
  "http_req_failed{phase:work}": ["rate<0.001"],                       // NFR-SCALE-01
  "checks{phase:work}": ["rate>0.999"],
  // A run that did no work must not pass (RA-6-04): no login may fail, every area had rows, every judged request
  // has samples
  login_failed: ["count<1"],
  empty_area: ["count<1"],
  "http_reqs{name:enrollment}": ["count>0"],
  "http_reqs{name:dropouts}": ["count>0"],
};
for (const level of levels) {
  thresholds[`http_req_duration{name:${DASHBOARD[level]}}`] = ["p(95)<200", "p(99)<500"];
  thresholds[`http_reqs{name:${DASHBOARD[level]}}`] = ["count>0"];
}
if (REFRESH) {
  // the night run ends before 06:00; refresh() throws when the job did not run, so this Trend is never empty
  thresholds.refresh_10k_hours = [`max<${NIGHT_HOURS}`];
}
const scenarios = {
  officers: {
    executor: "constant-arrival-rate",
    exec: "officers",
    rate: RATE,
    timeUnit: "1s",
    duration: DURATION,
    preAllocatedVUs: VUS,
    maxVUs: VUS,
  },
};
if (transferSchools >= 2) {
  // two VUs per pair: B's director and B's admin, one round over the pair's transfers each, both at once
  scenarios.transfers = { executor: "per-vu-iterations", exec: "transfers", vus: transferSchools, iterations: 1, maxDuration: "5m" };
  thresholds["http_req_duration{name:accept}"] = ["p(95)<300", "p(99)<800"];   // NFR-PERF-03
  thresholds["http_reqs{name:accept}"] = ["count>0"];
  thresholds.transfer_accepted = [`count==${(transferSchools / 2) * TRANSFERS}`];
  thresholds.transfer_wrong = ["count<1"];
}

export const options = {
  setupTimeout: `${JOB_WAIT_S + 600}s`,
  scenarios,
  thresholds,
  noCookiesReset: true,
  summaryTrendStats: ["avg", "med", "p(95)", "p(99)", "max", "count"],
};

const reported = {};

/** Prints the first failure of each kind, so a failed run shows why (status + error code). */
function report(who, name, res) {
  let code = "";
  try { code = res.json("code") ?? ""; } catch { /* not JSON */ }
  const what = `${name} ${res.status} ${code}`;
  if (!reported[what]) {
    reported[what] = true;
    console.warn(`${who}: ${what}`);
  }
}

/** Client address of a device: each VU (and each setup user) is its own address for the login limits. */
function address(n) {
  return `10.${(n >> 16) & 255}.${(n >> 8) & 255}.${n & 255}`;
}

function headers(ip, extra = {}) {
  const h = { "X-Forwarded-For": ip, Accept: "application/json", ...extra };
  const xsrf = http.cookieJar().cookiesForURL(BASE)["XSRF-TOKEN"];
  if (xsrf && xsrf.length) h["X-XSRF-TOKEN"] = xsrf[0];
  return h;
}

function login(username, password, ip, tags) {
  http.cookieJar().clear(BASE);
  http.get(`${BASE}/api/v1/auth/csrf`, { headers: headers(ip), tags: { ...tags, name: "csrf" } });
  return http.post(`${BASE}/api/v1/auth/login`, JSON.stringify({ username, password }),
    { headers: headers(ip, { "Content-Type": "application/json" }), tags: { ...tags, name: "login" } });
}

const scopeOf = (res) => res.json("user.roles.0.scopeId") ?? res.json("roles.0.scopeId");

/** Waits for a job to end; returns the job, or null after JOB_WAIT_S or when the job cannot be read (4xx). */
function waitJob(jobId, ip, tags) {
  const until = Date.now() + JOB_WAIT_S * 1000;
  while (Date.now() < until) {
    const res = http.get(`${BASE}/api/v1/jobs/${jobId}`, { headers: headers(ip), tags: { ...tags, name: "job" } });
    if (res.status === 200 && ["SUCCEEDED", "FAILED"].includes(res.json("status"))) return res.json();
    if (res.status >= 400 && res.status < 500) {
      report(`job ${jobId}`, "job", res);
      return null;
    }
    sleep(2);
  }
  return null;
}

/** Times one refresh of every school and projects it to the nation. */
function refresh(tags) {
  if (!hasAdmin) throw new Error("REFRESH=1 needs ADMIN_USERNAME and ADMIN_PASSWORD (or run with REFRESH=0)");
  const ip = address(300000);
  const res = login(ADMIN_USERNAME, ADMIN_PASSWORD, ip, tags);
  if (res.status !== 200) {
    report(ADMIN_USERNAME, "login", res);
    throw new Error("the admin cannot log in");
  }
  const queued = http.post(`${BASE}/api/v1/reports/refresh`, "{}",
    { headers: headers(ip, { "Content-Type": "application/json" }), tags: { ...tags, name: "refresh" } });
  if (queued.status !== 202) {
    report(ADMIN_USERNAME, "refresh", queued);
    throw new Error("the refresh was not queued");
  }
  const job = waitJob(queued.json("jobId"), ip, tags);
  if (!job || job.status !== "SUCCEEDED") throw new Error(`refresh ${job ? job.status : "timed out"}`);
  const schools = Number(job.result?.schools ?? 0);
  const failed = Number(job.result?.failed ?? 0);
  if (schools === 0 || failed > 0) throw new Error(`refresh counted ${schools} schools, ${failed} failed`);
  const seconds = (Date.parse(job.finishedAt) - Date.parse(job.createdAt)) / 1000;
  const perSchoolMs = (seconds * 1000) / schools;
  const hours = (perSchoolMs * TARGET_SCHOOLS) / 3_600_000;
  refreshSeconds.add(seconds);
  refreshPerSchool.add(perSchoolMs);
  refreshNational.add(hours);
  console.log(`Refresh: ${schools} schools in ${seconds.toFixed(1)} s = ${perSchoolMs.toFixed(1)} ms per school → ` +
    `${TARGET_SCHOOLS} schools in ${hours.toFixed(2)} h (limit ${NIGHT_HOURS} h, 01:00 → 06:00)`);
  http.cookieJar().clear(BASE);
}

/** For each pair: A's director asks for TRANSFERS transfers of A's students to B; B's classes by grade. */
function makeTransfers(tags) {
  const pairs = [];
  for (const { a, b } of PAIR_LIST) {
    const ipA = address(310000 + a);
    const ipB = address(310000 + b);
    const resB = login(`syn.s${pad(b, 5)}.director`, PASSWORD, ipB, tags);
    if (resB.status !== 200) {
      report(`school ${b}`, "login", resB);
      continue;
    }
    const schoolB = scopeOf(resB);
    const listB = http.get(`${BASE}/api/v1/schools/${schoolB}/classes`, { headers: headers(ipB), tags: { ...tags, name: "classes" } });
    const classByGrade = {};
    for (const c of listB.status === 200 ? listB.json("items") : []) {
      if (!classByGrade[c.gradeId]) classByGrade[c.gradeId] = c.id;
    }

    const resA = login(`syn.s${pad(a, 5)}.director`, PASSWORD, ipA, tags);
    if (resA.status !== 200) {
      report(`school ${a}`, "login", resA);
      continue;
    }
    const schoolA = scopeOf(resA);
    const listA = http.get(`${BASE}/api/v1/schools/${schoolA}/classes`, { headers: headers(ipA), tags: { ...tags, name: "classes" } });
    const candidates = (listA.status === 200 ? listA.json("items") : [])
      .filter((c) => c.students > 0 && classByGrade[c.gradeId]);
    const transfers = [];
    for (const c of candidates) {
      if (transfers.length >= TRANSFERS) break;
      const students = http.get(`${BASE}/api/v1/classes/${c.id}/students`, { headers: headers(ipA), tags: { ...tags, name: "students" } });
      for (const s of students.status === 200 ? students.json() : []) {
        if (transfers.length >= TRANSFERS) break;
        const req = http.post(`${BASE}/api/v1/transfers`, JSON.stringify({
          studentId: Number(s.studentId), toSchoolId: Number(schoolB), transferType: "MID_YEAR", reason: "Load test S7-T12",
        }), { headers: headers(ipA, { "Content-Type": "application/json" }), tags: { ...tags, name: "transfer" } });
        if (req.status === 201) {
          transfers.push({ id: req.json("id"), studentId: s.studentId, classId: classByGrade[c.gradeId] });
        } else {
          report(`school ${a}`, "transfer", req);
        }
      }
    }
    if (transfers.length < TRANSFERS) throw new Error(`school ${a} → ${b}: only ${transfers.length} transfers made`);
    pairs.push({ b, transfers });
  }
  http.cookieJar().clear(BASE);
  return pairs;
}

export function setup() {
  if (!PASSWORD) throw new Error("set SYNTH_PASSWORD");
  const tags = { phase: "setup" };
  if (REFRESH) refresh(tags);
  const pairs = transferSchools >= 2 ? makeTransfers(tags) : [];
  return { pairs };
}

// Per-VU state (each VU has its own copy of this module).
let me = null;

/** Opens the dashboard of the reader's area and one page of a report, as on report day. */
export function officers() {
  if (!me) {
    const reader = READERS[(exec.vu.idInTest - 1) % VUS];
    const ip = address(exec.vu.idInTest);
    const res = login(reader.username, reader.password, ip, { phase: "login" });
    if (!check(res, { "login ok": (r) => r.status === 200 }, { phase: "login" })) {
      loginFailed.add(1);
      report(reader.username, "login", res);
      return;                      // refused or busy: try again next round
    }
    me = { ...reader, ip, area: reader.level === "NATIONAL" ? null : scopeOf(res), turn: 0, cursor: null };
  }
  const tags = { phase: "work" };
  const path = me.level === "NATIONAL" ? "/api/v1/national/dashboard"
    : me.level === "PROVINCE" ? `/api/v1/provinces/${me.area}/dashboard`
      : me.level === "DISTRICT" ? `/api/v1/districts/${me.area}/dashboard`
        : `/api/v1/schools/${me.area}/dashboard`;
  const dash = http.get(`${BASE}${path}`, { headers: headers(me.ip), tags: { ...tags, name: DASHBOARD[me.level] } });
  const ok = check(dash, { "dashboard 200": (r) => r.status === 200 }, tags);
  if (!ok) report(me.username, DASHBOARD[me.level], dash);
  else if (!dash.json("dataAsOf") || (me.level !== "SCHOOL" && dash.json("rows").length === 0)) emptyArea.add(1);

  // the report: enrollment and dropouts in turn; every third round the next page, like an officer scrolling
  const kind = me.turn % 2 === 0 ? "enrollment" : "dropouts";
  const scope = me.level === "NATIONAL" ? "scope=NATIONAL" : `scope=${me.level}&id=${me.area}`;
  const next = me.turn % 3 === 2 && me.cursor ? `&cursor=${encodeURIComponent(me.cursor)}` : "";
  const page = http.get(`${BASE}/api/v1/reports/${kind}?${scope}${next}`, { headers: headers(me.ip), tags: { ...tags, name: kind } });
  if (check(page, { "report 200": (r) => r.status === 200 }, tags)) {
    me.cursor = page.json("page.nextCursor");
    if (kind === "enrollment" && !next && page.json("items").length === 0) emptyArea.add(1);
  } else {
    report(me.username, kind, page);
  }
  me.turn++;
}

/** B's director (even VU) or admin (odd VU) accepts every transfer of the pair at once with the other. */
export function transfers(data) {
  const n = exec.scenario.iterationInTest;     // 0 .. 2 × pairs − 1: one iteration per VU
  const pair = data.pairs[Math.floor(n / 2)];
  if (!pair) return;
  const who = `syn.s${pad(pair.b, 5)}.${n % 2 === 0 ? "director" : "admin"}`;
  const ip = address(320000 + n);
  const res = login(who, PASSWORD, ip, { phase: "login" });
  if (!check(res, { "login ok": (r) => r.status === 200 }, { phase: "login" })) {
    loginFailed.add(1);
    report(who, "login", res);
    return;
  }
  const tags = { phase: "race" };
  for (const t of pair.transfers) {
    const read = http.get(`${BASE}/api/v1/transfers/${t.id}`, { headers: headers(ip), tags: { ...tags, name: "transfer_read" } });
    if (read.status !== 200) {
      wrong.add(1);
      report(who, "transfer_read", read);
      continue;
    }
    if (read.json("transfer.status") !== "REQUESTED") {
      lost.add(1);                 // the other one already accepted it
      continue;
    }
    const acc = http.post(`${BASE}/api/v1/transfers/${t.id}/accept`,
      JSON.stringify({ version: read.json("transfer.version"), classId: Number(t.classId) }),
      { headers: headers(ip, { "Content-Type": "application/json" }), tags: { ...tags, name: "accept" } });
    if (acc.status === 200) accepted.add(1);
    else if (acc.status === 409) lost.add(1);
    else {
      wrong.add(1);
      report(who, "accept", acc);
    }
  }
}

/** Every transfer accepted, every student in B's class exactly once. */
export function teardown(data) {
  for (const pair of data.pairs ?? []) {
    const ip = address(330000 + pair.b);
    const res = login(`syn.s${pad(pair.b, 5)}.director`, PASSWORD, ip, { phase: "teardown" });
    if (res.status !== 200) {
      wrong.add(1);
      continue;
    }
    const classes = {};
    for (const t of pair.transfers) {
      const row = http.get(`${BASE}/api/v1/transfers/${t.id}`, { headers: headers(ip), tags: { phase: "teardown", name: "transfer_read" } });
      if (row.status !== 200 || row.json("transfer.status") !== "ACCEPTED") {
        wrong.add(1);
        console.warn(`transfer ${t.id}: ${row.status} ${row.status === 200 ? row.json("transfer.status") : ""}`);
      }
      if (!classes[t.classId]) {
        const list = http.get(`${BASE}/api/v1/classes/${t.classId}/students`, { headers: headers(ip), tags: { phase: "teardown", name: "students" } });
        classes[t.classId] = list.status === 200 ? list.json().map((s) => s.studentId) : [];
      }
      const times = classes[t.classId].filter((id) => id === t.studentId).length;
      if (times !== 1) {
        wrong.add(1);
        console.warn(`student ${t.studentId} is in class ${t.classId} ${times} times`);
      }
    }
  }
}
