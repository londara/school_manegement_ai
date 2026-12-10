// req: S5-T11, RA-4-04, NFR-PERF-01 (published results / report books are cached reads: p95 ≤ 50 ms, p99 ≤ 150 ms),
// NFR-PERF-02 (normal reads: p95 ≤ 200 ms, p99 ≤ 500 ms), NFR-SCALE-01 (errors < 0.1 %), NFR-PERF-05 (PDF jobs) —
// "results day" load test.
//
// Just after a school publishes a test's results, the parents open the app on their phones. Each virtual user is
// one synthetic parent (src/infra/testdata, loaded with --scores --parents) on their own phone: it logs in once,
// then each iteration does what the home screen does (API-PAR-01..04): my children, one child's summary, the list
// of published report books, and the report book itself. Like a browser it sends the ETag it got last time
// (If-None-Match), so an unchanged answer is a 304 without a body.
//
// setup() first makes the results exist, as the directors would: for each school it locks the first test, runs
// the school's calculation (job) and publishes every class (already done → left as it is). With PDF_CLASSES > 0
// it then also asks for that many class report book PDFs (one job each, ADR-009) and reports how long the jobs
// took — the base for the "PDFs for 10,000 schools" extrapolation. That part needs Chromium on the backend
// (APP_PDF_CHROMIUM_PATH); CI's smoke leaves it at 0.
//
//   SYNTH_PASSWORD=... k6 run -e SCHOOLS=10 -e PARENTS=10 -e RATE=20 -e DURATION=1m results-day.js
//
// See README.md for the parameters and how to read the result.
import { check, sleep } from "k6";
import exec from "k6/execution";
import http from "k6/http";
import { Counter, Trend } from "k6/metrics";

const BASE = __ENV.BASE_URL || "http://localhost:8080";
const PASSWORD = __ENV.SYNTH_PASSWORD;
const SCHOOLS = Number(__ENV.SCHOOLS || 10);           // synthetic schools 1..SCHOOLS (published in setup)
const PARENTS = Number(__ENV.PARENTS || 10);           // parent logins per school (p0001..)
const RATE = Number(__ENV.RATE || 10);                 // home screen opens per second
const DURATION = __ENV.DURATION || "1m";
const VUS = Math.min(Number(__ENV.VUS || 100), SCHOOLS * PARENTS);   // one parent per VU, never shared
const PDF_CLASSES = Number(__ENV.PDF_CLASSES || 0);    // class report book PDFs to time in setup (0 = none)
const JOB_WAIT_S = Number(__ENV.JOB_WAIT_S || 600);    // longest wait for the setup jobs
// RAMP (e.g. 60s): the rate climbs from 1/s to RATE first, so parents join (and log in) over time, as they do after
// the "results are out" message; the ramp is measured too.
const RAMP = __ENV.RAMP || "";

const loginFailed = new Counter("login_failed");
const booksRead = new Counter("books_read");           // report books opened (200 or 304)
const notModified = new Counter("not_modified");       // answers that were 304 (ETag)
const noChild = new Counter("no_child");               // parents without a child or without a published book
const pdfJobSeconds = new Trend("pdf_job_seconds");    // queue → finished, per class PDF (setup)

export const options = {
  setupTimeout: `${JOB_WAIT_S + 300}s`,
  scenarios: {
    resultsDay: RAMP ? {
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
    "http_req_duration{name:book}": ["p(95)<50", "p(99)<150"],        // NFR-PERF-01 (cached once published)
    "http_req_duration{name:children}": ["p(95)<200", "p(99)<500"],   // NFR-PERF-02
    "http_req_duration{name:summary}": ["p(95)<200", "p(99)<500"],
    "http_req_duration{name:results}": ["p(95)<200", "p(99)<500"],
    "http_req_failed{phase:work}": ["rate<0.001"],                    // NFR-SCALE-01
    "checks{phase:work}": ["rate>0.999"],
    // A run that did no work must not pass: no login may fail and report books must have been read
    login_failed: ["count<1"],
    books_read: ["count>0"],
    // RA-6-04: an empty Trend reads 0 and would pass the time limits, so every judged request must have samples
    "http_reqs{name:book}": ["count>0"],
    "http_reqs{name:children}": ["count>0"],
    "http_reqs{name:summary}": ["count>0"],
    "http_reqs{name:results}": ["count>0"],
  },
  noCookiesReset: true,
  summaryTrendStats: ["avg", "med", "p(95)", "p(99)", "max", "count"],
};

const pad = (n, w) => String(n).padStart(w, "0");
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

/** Client address of a phone: each VU (and each setup director) is its own address for the login limits. */
function address(n) {
  return `10.${(n >> 16) & 255}.${(n >> 8) & 255}.${n & 255}`;
}

function headers(ip, extra = {}) {
  const h = { "X-Forwarded-For": ip, Accept: "application/json", ...extra };
  const xsrf = http.cookieJar().cookiesForURL(BASE)["XSRF-TOKEN"];
  if (xsrf && xsrf.length) h["X-XSRF-TOKEN"] = xsrf[0];
  return h;
}

function login(username, ip, tags) {
  http.get(`${BASE}/api/v1/auth/csrf`, { headers: headers(ip), tags: { ...tags, name: "csrf" } });
  return http.post(`${BASE}/api/v1/auth/login`, JSON.stringify({ username, password: PASSWORD }),
    { headers: headers(ip, { "Content-Type": "application/json" }), tags: { ...tags, name: "login" } });
}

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
    sleep(1);
  }
  return null;
}

/**
 * As each school's director: lock the first test, calculate the school's results for it, publish every class.
 * Optionally queue class report book PDFs and time them. Not measured as work.
 */
export function setup() {
  if (!PASSWORD) throw new Error("set SYNTH_PASSWORD");
  const tags = { phase: "setup" };
  let published = 0;
  const pdfJobs = [];
  for (let s = 1; s <= SCHOOLS; s++) {
    const who = `syn.s${pad(s, 5)}.director`;
    const ip = address(200000 + s);
    http.cookieJar().clear(BASE);
    const res = login(who, ip, tags);
    if (res.status !== 200) {
      report(who, "login", res);
      continue;
    }
    const schoolId = res.json("user.roles.0.scopeId") ?? res.json("roles.0.scopeId");
    const years = http.get(`${BASE}/api/v1/academic-years`, { headers: headers(ip), tags: { ...tags, name: "years" } });
    const year = years.status === 200 ? years.json("items").find((y) => y.current) : null;
    if (!year || !schoolId) {
      report(who, "year", years);
      continue;
    }
    const periods = http.get(`${BASE}/api/v1/academic-years/${year.id}/assessment-periods?schoolId=${schoolId}`,
      { headers: headers(ip), tags: { ...tags, name: "periods" } });
    const period = periods.status === 200 ? periods.json().sort((a, b) => a.sortOrder - b.sortOrder)[0] : null;
    if (!period) continue;
    const path = `${BASE}/api/v1/schools/${schoolId}`;
    const json = headers(ip, { "Content-Type": "application/json" });
    if (!period.locked) {
      const lock = http.post(`${path}/assessment-periods/${period.id}/lock`, "{}", { headers: json, tags: { ...tags, name: "lock" } });
      if (lock.status !== 200) report(who, "lock", lock);
    }
    const body = JSON.stringify({ resultType: "PERIOD", assessmentPeriodId: period.id });
    const calc = http.post(`${path}/results/calculate`, body, { headers: json, tags: { ...tags, name: "calculate" } });
    if (calc.status === 202) {
      const job = waitJob(calc.json("jobId"), ip, tags);
      if (!job || job.status !== "SUCCEEDED") console.warn(`${who}: calculation ${job ? job.status : "timed out"}`);
    } else if (calc.status !== 409) {   // 409: already published (an earlier run) or still running
      report(who, "calculate", calc);
    }
    const overview = http.get(`${path}/scores/overview?assessmentPeriodId=${period.id}`,
      { headers: headers(ip), tags: { ...tags, name: "overview" } });
    const classes = overview.status === 200 ? overview.json("classes") : [];
    for (const c of classes) {
      const pub = http.post(`${BASE}/api/v1/classes/${c.classId}/results/publish`, body,
        { headers: json, tags: { ...tags, name: "publish" } });
      if (pub.status === 200) published++;
      else report(who, "publish", pub);
      if (pdfJobs.length < PDF_CLASSES) {
        const pdf = http.post(`${BASE}/api/v1/classes/${c.classId}/report-books/pdf`, body,
          { headers: json, tags: { ...tags, name: "pdf" } });
        if (pdf.status === 202) pdfJobs.push({ id: pdf.json("jobId"), who, ip, students: c.students });
        else report(who, "pdf", pdf);
      }
    }
  }
  if (published === 0) throw new Error("setup published no class: check the synthetic data (--scores --parents)");

  // The PDF jobs run on the worker while setup waits; each job's own time comes from the queue (created → finished).
  if (pdfJobs.length > 0) {
    const started = Date.now();
    let students = 0;
    let failed = 0;
    let first = Infinity;
    let last = 0;
    // one login per director (a new login for every job would end the earlier sessions: session limit per user)
    let current = null;
    for (const j of pdfJobs) {
      if (current !== j.who) {
        http.cookieJar().clear(BASE);
        login(j.who, j.ip, tags);
        current = j.who;
      }
      const job = waitJob(j.id, j.ip, tags);
      if (!job || job.status !== "SUCCEEDED") {
        failed++;
        console.warn(`pdf job ${j.id}: ${job ? `${job.status} ${job.error?.code ?? ""}` : "timed out"}`);
        continue;
      }
      pdfJobSeconds.add((Date.parse(job.finishedAt) - Date.parse(job.createdAt)) / 1000);
      first = Math.min(first, Date.parse(job.createdAt));
      last = Math.max(last, Date.parse(job.finishedAt));
      students += j.students;
    }
    const span = (last - first) / 1000;
    const done = pdfJobs.length - failed;
    console.log(`PDF: ${done} class PDFs (${students} students) done, ${failed} failed; first queued → last ` +
      `finished ${span.toFixed(0)} s = ${(done / Math.max(span, 1) * 60).toFixed(1)} classes/min ` +
      `(waited ${((Date.now() - started) / 1000).toFixed(0)} s after publishing)`);
  }
  http.cookieJar().clear(BASE);
  return { published };
}

// Per-VU state (each VU has its own copy of this module).
let me = null;
const etags = {};

/** GET with the ETag of the last answer (If-None-Match), like a browser; 200 and 304 both count as success. */
function read(url, name) {
  const extra = etags[url] ? { "If-None-Match": etags[url] } : {};
  const res = http.get(url, { headers: headers(me.ip, extra), tags: { phase: "work", name } });
  if (res.status === 200 && res.headers.Etag) etags[url] = res.headers.Etag;
  if (res.status === 304) notModified.add(1);
  return res;
}

/** The body of a 200, or the last body this VU saw for the URL on a 304. */
const bodies = {};
function body(url, res) {
  if (res.status === 200) bodies[url] = res.json();
  return bodies[url];
}

export default function () {
  if (!me) {
    const vu = exec.vu.idInTest - 1;
    const school = (vu % SCHOOLS) + 1;
    const parent = Math.floor(vu / SCHOOLS) + 1;
    const username = `syn.s${pad(school, 5)}.p${pad(parent, 4)}`;
    const ip = address(exec.vu.idInTest);
    const res = login(username, ip, { phase: "login" });
    if (!check(res, { "login ok": (r) => r.status === 200 }, { phase: "login" })) {
      loginFailed.add(1);
      report(username, "login", res);
      return;                      // refused or busy: try again next round
    }
    me = { username, ip, turn: 0 };
  }
  const tags = { phase: "work" };
  const ok = (name) => ({ [`${name} 200/304`]: (r) => r.status === 200 || r.status === 304 });

  const childrenUrl = `${BASE}/api/v1/me/children`;
  const list = read(childrenUrl, "children");
  if (!check(list, ok("children"), tags)) return report(me.username, "children", list);
  const children = body(childrenUrl, list) ?? [];
  if (children.length === 0) {
    noChild.add(1);
    return;
  }
  const child = children[me.turn++ % children.length];
  const base = `${BASE}/api/v1/me/children/${child.studentId}`;

  const summary = read(`${base}/summary`, "summary");
  if (!check(summary, ok("summary"), tags)) return report(me.username, "summary", summary);
  const yearId = child.placement?.academicYearId;
  if (!yearId) {
    noChild.add(1);
    return;
  }
  const resultsUrl = `${base}/results?academicYearId=${yearId}`;
  const results = read(resultsUrl, "results");
  if (!check(results, ok("results"), tags)) return report(me.username, "results", results);
  const book = (body(resultsUrl, results) ?? []).find((r) => r.resultType === "PERIOD");
  if (!book) {
    noChild.add(1);
    return;
  }
  const bookRes = read(`${base}/report-book?academicYearId=${yearId}&resultType=PERIOD&assessmentPeriodId=${book.periodId}`,
    "book");
  if (check(bookRes, ok("book"), tags)) booksRead.add(1);
  else report(me.username, "book", bookRes);
}

/** Short text summary + JSON for the sprint log. */
export function handleSummary(data) {
  const m = data.metrics;
  const trend = (name) => m[name]?.values ?? {};
  const ms = (v) => (v === undefined ? "–" : `${v.toFixed(1)} ms`);
  const line = (label, name, limit) => {
    const t = trend(`http_req_duration{name:${name}}`);
    return `  ${label.padEnd(9)} p95 ${ms(t["p(95)"])}  p99 ${ms(t["p(99)"])}  max ${ms(t.max)}  (limit ${limit})`;
  };
  const failed = m["http_req_failed{phase:work}"]?.values?.rate ?? 0;
  const seconds = (data.state?.testRunDurationMs ?? 0) / 1000;
  const books = m.books_read?.values?.count ?? 0;
  const pdf = trend("pdf_job_seconds");
  const text = [
    `results day: ${SCHOOLS} schools × ${PARENTS} parents, target ${RATE} home screens/s for ${DURATION}` +
      (RAMP ? ` after a ${RAMP} ramp` : ""),
    line("children", "children", "200 / 500"),
    line("summary", "summary", "200 / 500"),
    line("results", "results", "200 / 500"),
    line("book", "book", "50 / 150, cached"),
    `  ${books} report books read; ${m.not_modified?.values?.count ?? 0} answers were 304 (ETag); ` +
      `no child / no book ${m.no_child?.values?.count ?? 0}; failed logins ${m.login_failed?.values?.count ?? 0}; ` +
      `dropped ${m.dropped_iterations?.values?.count ?? 0}; errors ${(failed * 100).toFixed(2)} %; ` +
      `${(books / Math.max(seconds, 1)).toFixed(1)} books/s`,
    ...(pdf.count ? [`  PDF jobs: ${pdf.count} classes, per job avg ${pdf.avg.toFixed(1)} s, p95 ` +
      `${pdf["p(95)"].toFixed(1)} s, max ${pdf.max.toFixed(1)} s (queue → finished)`] : []),
  ].join("\n");
  const out = { stdout: `${text}\n` };
  if (__ENV.SUMMARY_JSON) out[__ENV.SUMMARY_JSON] = JSON.stringify(data, null, 2);
  return out;
}
