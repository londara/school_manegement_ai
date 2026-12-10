// req: S6-T11, ADR-010 (fan-out, mock Bot API), ADR-007 #6, NFR-AVAIL-04, TEST-PLAN §6 — Telegram fan-out and
// webhook burst load test.
//
// Two things are measured against the mock Bot API (the backend's /mock-telegram, local profile only):
//
// 1. Fan-out. setup() makes the backend send many messages at once, as on a busy day: each school's director posts
//    an announcement to the parents "also on Telegram" (lowest priority), and with RESULTS=1 also publishes the
//    first test (results-ready messages, higher priority). teardown() then waits until every expected message has
//    arrived at the mock and checks, from the time the mock received each message:
//      - the bot never sent more than LIMIT messages in one second (Telegram allows ~30 / s per bot),
//      - one chat never got two messages less than ~1 s apart,
//      - no message was lost: every linked parent of every school got the announcement (the synthetic data links
//        every second parent: chat 800000000000 + school × 10000 + guardian number, guardians 1, 3, 5 …),
//      - no message was doubled (the same text to the same chat twice),
//      - 429 answers (APP_TELEGRAM_MOCK_TOO_MANY_EVERY on the backend) were survived: everything still arrived.
//    It prints the delivery rate and the time 1,000,000 messages would take one bot at that rate.
//
// 2. Webhook burst (the test's main load). Telegram calls the webhook for every message a user sends the bot; the
//    endpoint checks the secret, drops a repeated update ID and only queues a job, so it must answer fast even
//    while the sender is busy: p95 ≤ 1 s (API-COM-08), and in practice far less. One update in ten is sent again
//    (Telegram retries when it gets no 200 in time); a repeat must also get 200 and nothing more is done.
//    The chats are unknown to the bot (900000000000 + n), so the bot answers each once with "link first".
//
//   SYNTH_PASSWORD=... k6 run -e SCHOOLS=10 -e STUDENTS=30 -e RATE=50 -e DURATION=30s telegram-fanout.js
//
// See README.md for the parameters and how to read the result.

import { check, sleep } from "k6";
import exec from "k6/execution";
import http from "k6/http";
import { Counter, Trend } from "k6/metrics";

const BASE = __ENV.BASE_URL || "http://localhost:8080";
const PASSWORD = __ENV.SYNTH_PASSWORD;
const SCHOOLS = Number(__ENV.SCHOOLS || 10);           // synthetic schools 1..SCHOOLS post an announcement
const STUDENTS = Number(__ENV.STUDENTS || 30);         // --students of the generator: gives the linked parents
const FIRST_SCHOOL = Number(__ENV.FIRST_SCHOOL || 1);
// schools whose families other tests changed (CI: the promotion E2E graduates 6A of school 7, so its parents are
// no longer parents of the school and rightly get no announcement)
const SKIP_SCHOOLS = new Set((__ENV.SKIP_SCHOOLS || "").split(",").filter(Boolean).map(Number));
// the burst writes from this many chats, so each chat sends several updates and the bot's answers to one chat
// must keep the ~1 s gap (with a new chat per update the gap check would have nothing to measure)
const WEBHOOK_CHATS = Number(__ENV.WEBHOOK_CHATS || 50);
const RESULTS = __ENV.RESULTS === "1";                 // also publish the first test (results-ready messages)
const RATE = Number(__ENV.RATE || 20);                 // webhook updates per second
const DURATION = __ENV.DURATION || "30s";
const VUS = Number(__ENV.VUS || 20);
const BOT = Number(__ENV.BOT || 1);
const WEBHOOK_SECRET = __ENV.WEBHOOK_SECRET || "local-mock-secret";   // the local profile's fake secret
const LIMIT = Number(__ENV.LIMIT || 30);               // most messages one bot may send in a second (Telegram)
const DRAIN_S = Number(__ENV.DRAIN_S || 900);          // longest wait for every expected message
const JOB_WAIT_S = Number(__ENV.JOB_WAIT_S || 600);

const loginFailed = new Counter("login_failed");
const posted = new Counter("announcements_posted");
const expected = new Counter("telegram_expected");     // announcement messages that must arrive
const delivered = new Counter("telegram_delivered");   // of those, arrived
const lost = new Counter("telegram_lost");
const doubled = new Counter("telegram_doubled");       // an announcement to the same chat more than once
const peak = new Trend("telegram_peak_per_second");    // most messages in one calendar second (one sample)
const peakSliding = new Trend("telegram_peak_any_1s"); // most messages in any 1 s window (one sample)
const chatGap = new Trend("telegram_min_chat_gap_ms"); // shortest gap between two messages to one chat
const rate = new Trend("telegram_messages_per_second");// delivery rate over the fan-out (one sample)
const rejected = new Counter("telegram_429");          // send calls the mock answered with 429
const repeats = new Counter("webhook_repeats");

export const options = {
  setupTimeout: `${JOB_WAIT_S + 600}s`,
  teardownTimeout: `${DRAIN_S + 120}s`,
  scenarios: {
    webhook: {
      executor: "constant-arrival-rate",
      rate: RATE,
      timeUnit: "1s",
      duration: DURATION,
      preAllocatedVUs: VUS,
      maxVUs: VUS,
    },
  },
  thresholds: {
    "http_req_duration{name:webhook}": ["p(95)<1000", "p(99)<2000"],   // API-COM-08: answer within 1 s
    "http_req_failed{phase:work}": ["rate<0.001"],                    // NFR-SCALE-01
    "checks{phase:work}": ["rate>0.999"],
    telegram_peak_per_second: [`max<=${LIMIT}`],                       // never above Telegram's limit per bot
    telegram_min_chat_gap_ms: ["min>=900"],                            // ~1 message / s per chat
    telegram_lost: ["count<1"],
    telegram_doubled: ["count<1"],
    // a run that did no work must not pass
    login_failed: ["count<1"],
    announcements_posted: ["count>0"],
    telegram_delivered: ["count>0"],
    // RA-6-04: an empty Trend reads 0 and would pass the time limits, so every judged request must have samples
    "http_reqs{name:webhook}": ["count>0"],
  },
  summaryTrendStats: ["avg", "min", "med", "p(95)", "max", "count"],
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

function waitJob(jobId, ip, tags) {
  const until = Date.now() + JOB_WAIT_S * 1000;
  while (Date.now() < until) {
    const res = http.get(`${BASE}/api/v1/jobs/${jobId}`, { headers: headers(ip), tags: { ...tags, name: "job" } });
    if (res.status === 200 && ["SUCCEEDED", "FAILED"].includes(res.json("status"))) return res.json();
    if (res.status >= 400 && res.status < 500) return null;
    sleep(1);
  }
  return null;
}

/** Chats the synthetic data linked for a school: guardians 1, 3, 5 … (every fourth student is a sibling). */
export function linkedChats(school, students) {
  const guardians = students - Math.floor(students / 4);
  const chats = [];
  for (let g = 1; g <= guardians; g += 2) chats.push(800_000_000_000 + school * 10_000 + g);
  return chats;
}

/** Milliseconds since 1970 of an ISO instant with up to nanoseconds ("…T07:45:00.123456789Z"). */
export function instantMs(iso) {
  if (typeof iso === "number") return iso * 1000;   // seconds, if dates were ever written as numbers
  const m = /^(.*T\d\d:\d\d:\d\d)(?:\.(\d+))?Z$/.exec(iso);
  if (!m) return Date.parse(iso);
  return Date.parse(`${m[1]}Z`) + Number(`0.${m[2] ?? "0"}`) * 1000;
}

/** Publishes the first test of a school (lock, calculate, publish every class) — results-ready messages. */
function publishFirstTest(who, ip, schoolId, tags) {
  const years = http.get(`${BASE}/api/v1/academic-years`, { headers: headers(ip), tags: { ...tags, name: "years" } });
  const year = years.status === 200 ? years.json("items").find((y) => y.current) : null;
  if (!year) return;
  const periods = http.get(`${BASE}/api/v1/academic-years/${year.id}/assessment-periods?schoolId=${schoolId}`,
    { headers: headers(ip), tags: { ...tags, name: "periods" } });
  const period = periods.status === 200 ? periods.json().sort((a, b) => a.sortOrder - b.sortOrder)[0] : null;
  if (!period) return;
  const path = `${BASE}/api/v1/schools/${schoolId}`;
  const json = headers(ip, { "Content-Type": "application/json" });
  if (!period.locked) http.post(`${path}/assessment-periods/${period.id}/lock`, "{}", { headers: json, tags: { ...tags, name: "lock" } });
  const body = JSON.stringify({ resultType: "PERIOD", assessmentPeriodId: period.id });
  const calc = http.post(`${path}/results/calculate`, body, { headers: json, tags: { ...tags, name: "calculate" } });
  if (calc.status === 202) waitJob(calc.json("jobId"), ip, tags);
  const overview = http.get(`${path}/scores/overview?assessmentPeriodId=${period.id}`,
    { headers: headers(ip), tags: { ...tags, name: "overview" } });
  for (const c of overview.status === 200 ? overview.json("classes") : []) {
    const pub = http.post(`${BASE}/api/v1/classes/${c.classId}/results/publish`, body, { headers: json, tags: { ...tags, name: "publish" } });
    if (pub.status !== 200) report(who, "publish", pub);
  }
}

/**
 * Clears the mock's record, then as each school's director posts one announcement to the parents, also on
 * Telegram (and with RESULTS=1 publishes the first test). The titles carry a run token, so teardown() can tell
 * this run's messages from older ones. Not measured as work.
 */
export function setup() {
  if (!PASSWORD) throw new Error("set SYNTH_PASSWORD");
  const tags = { phase: "setup" };
  const clear = http.del(`${BASE}/mock-telegram/messages`, null, { tags: { ...tags, name: "mock" } });
  if (clear.status !== 200) throw new Error(`the mock Bot API is not on (${clear.status}): local profile only`);
  const run = `${Date.now().toString(36)}`;
  const started = Date.now();
  const schools = [];
  for (let s = FIRST_SCHOOL; s < FIRST_SCHOOL + SCHOOLS; s++) {
    if (SKIP_SCHOOLS.has(s)) continue;
    const who = `syn.s${pad(s, 5)}.director`;
    const ip = address(300000 + s);
    http.cookieJar().clear(BASE);
    const res = login(who, ip, tags);
    if (res.status !== 200) {
      loginFailed.add(1);
      report(who, "login", res);
      continue;
    }
    const schoolId = res.json("user.roles.0.scopeId") ?? res.json("roles.0.scopeId");
    const title = `Load ${run} s${s}`;
    const ann = http.post(`${BASE}/api/v1/announcements`, JSON.stringify({
      schoolId, audience: "PARENTS", title, body: "Synthetic load test announcement.", sendTelegram: true,
    }), { headers: headers(ip, { "Content-Type": "application/json" }), tags: { ...tags, name: "announce" } });
    if (ann.status !== 201) {
      report(who, "announce", ann);
      continue;
    }
    posted.add(1);
    schools.push({ school: s, title });
    if (RESULTS) publishFirstTest(who, ip, schoolId, tags);
  }
  http.cookieJar().clear(BASE);
  return { run, started, schools };
}

// Webhook burst: each iteration is one update from a chat the bot does not know.
export default function () {
  const n = exec.scenario.iterationInTest;
  const repeat = n > 0 && n % 10 === 0;          // Telegram resends an update when it got no 200 in time
  const id = repeat ? 1_000_000 + n - 1 : 1_000_000 + n;
  if (repeat) repeats.add(1);
  const update = {
    update_id: id,
    message: { message_id: id, date: Math.floor(Date.now() / 1000), text: "hello",
      chat: { id: 900_000_000_000 + (id % WEBHOOK_CHATS), type: "private" },
      from: { id: 900_000_000_000 + (id % WEBHOOK_CHATS) } },
  };
  const res = http.post(`${BASE}/api/v1/integrations/telegram/webhook/${BOT}`, JSON.stringify(update), {
    headers: { "Content-Type": "application/json", "X-Telegram-Bot-Api-Secret-Token": WEBHOOK_SECRET },
    tags: { phase: "work", name: "webhook" },
  });
  if (!check(res, { "webhook 200": (r) => r.status === 200 }, { phase: "work" })) report("webhook", "webhook", res);
}

/** Waits until every expected announcement message reached the mock, then checks rate, gaps, losses, doubles. */
export function teardown(data) {
  const want = new Map();                       // "chat|title" → not yet seen
  for (const { school, title } of data.schools) {
    for (const chat of linkedChats(school, STUDENTS)) want.set(`${chat}|${title}`, true);
  }
  expected.add(want.size);
  const until = Date.now() + DRAIN_S * 1000;
  let items = [];
  let calls = 0;
  let missing = want.size;
  while (true) {
    const res = http.get(`${BASE}/mock-telegram/messages`, { tags: { phase: "check", name: "mock" }, timeout: "120s" });
    if (res.status === 200) {
      items = res.json("items");
      calls = res.json("calls");
      const seen = new Set(items.map((m) => `${m.chatId}|${m.text.split("\n")[0]}`));
      missing = [...want.keys()].filter((k) => !seen.has(k)).length;
    }
    if (missing === 0 || Date.now() > until) break;
    sleep(2);
  }
  // Doubles: one of this run's announcements to the same chat more than once. The bot's answers are left out:
  // each chat writes several updates and rightly gets the same help text for each (a resent update is shown by
  // the webhook's "handled once" check, not here)
  const count = new Map();
  for (const m of items) {
    if (!want.has(`${m.chatId}|${m.text.split("\n")[0]}`)) continue;
    count.set(`${m.chatId}|${m.text}`, (count.get(`${m.chatId}|${m.text}`) ?? 0) + 1);
  }
  let twice = 0;
  for (const c of count.values()) if (c > 1) twice += c - 1;
  doubled.add(twice);
  lost.add(missing);
  // a failed run says which messages: the missing "chat|title" pairs and the texts sent twice (first 10 of each)
  if (missing > 0) {
    const seen = new Set(items.map((m) => `${m.chatId}|${m.text.split("\n")[0]}`));
    console.warn(`missing: ${[...want.keys()].filter((k) => !seen.has(k)).slice(0, 10).join(", ")}`);
  }
  if (twice > 0) {
    console.warn(`sent twice: ${[...count.entries()].filter(([, c]) => c > 1).slice(0, 10)
      .map(([k, c]) => `${k.split("\n")[0]} ×${c}`).join(", ")}`);
  }
  delivered.add(want.size - missing);
  rejected.add(Math.max(0, calls - items.length));

  // Rate: per calendar second (what the limiter counts) and in any 1 s window; per-chat gap
  const times = items.map((m) => ({ chat: m.chatId, t: instantMs(m.at), text: m.text.split("\n")[0].slice(0, 60) }))
    .sort((a, b) => a.t - b.t);
  const perSecond = new Map();
  for (const { t } of times) perSecond.set(Math.floor(t / 1000), (perSecond.get(Math.floor(t / 1000)) ?? 0) + 1);
  peak.add(Math.max(0, ...perSecond.values()));
  let sliding = 0;
  for (let i = 0, j = 0; i < times.length; i++) {
    while (times[i].t - times[j].t >= 1000) j++;
    sliding = Math.max(sliding, i - j + 1);
  }
  peakSliding.add(sliding);
  const lastByChat = new Map();
  let gap = Infinity;
  let close = "";
  for (const { chat, t, text } of times) {
    const last = lastByChat.get(chat);
    if (last && t - last.t < gap) {
      gap = t - last.t;
      close = `chat ${chat}: "${last.text}" then "${text}"`;
    }
    lastByChat.set(chat, { t, text });
  }
  if (gap < 900) console.warn(`shortest gap ${gap.toFixed(1)} ms, ${close}`);
  if (gap !== Infinity) chatGap.add(gap);
  else console.warn("no chat got two messages: the per-chat gap was not measured");
  if (times.length > 1) {
    const span = (times[times.length - 1].t - times[0].t) / 1000;
    rate.add(times.length / Math.max(span, 1));
  }
  console.log(`fan-out: ${items.length} messages at the mock (${want.size - missing} of ${want.size} expected ` +
    `announcement messages), ${Math.max(0, calls - items.length)} answered 429, ` +
    `waited ${((Date.now() - data.started) / 1000).toFixed(0)} s from the first post`);
}

export function handleSummary(data) {
  const m = data.metrics;
  const v = (name, stat) => m[name]?.values?.[stat];
  const ms = (x) => (x === undefined ? "–" : `${x.toFixed(1)} ms`);
  const perSecond = v("telegram_messages_per_second", "avg");
  const million = perSecond ? `${(1_000_000 / perSecond / 3600).toFixed(1)} h` : "–";
  const text = [
    `telegram: ${SCHOOLS} schools (${STUDENTS} students each)${RESULTS ? " + results published" : ""}; webhook ` +
      `${RATE} updates/s for ${DURATION}`,
    `  webhook   p95 ${ms(v("http_req_duration{name:webhook}", "p(95)"))}  p99 ` +
      `${ms(v("http_req_duration{name:webhook}", "p(99)"))}  max ${ms(v("http_req_duration{name:webhook}", "max"))}` +
      `  (limit 1000 ms); ${v("webhook_repeats", "count") ?? 0} repeated updates; errors ` +
      `${((v("http_req_failed{phase:work}", "rate") ?? 0) * 100).toFixed(2)} %`,
    `  fan-out   ${v("telegram_delivered", "count") ?? 0} of ${v("telegram_expected", "count") ?? 0} announcement ` +
      `messages arrived; lost ${v("telegram_lost", "count") ?? 0}, doubled ${v("telegram_doubled", "count") ?? 0}, ` +
      `429 answers ${v("telegram_429", "count") ?? 0}`,
    `  rate      peak ${v("telegram_peak_per_second", "max") ?? "–"} / calendar second (limit ${LIMIT}), ` +
      `${v("telegram_peak_any_1s", "max") ?? "–"} in any 1 s window; shortest gap to one chat ` +
      `${ms(v("telegram_min_chat_gap_ms", "min"))}; delivery ${perSecond ? perSecond.toFixed(1) : "–"} messages/s ` +
      `→ 1,000,000 messages ≈ ${million} per bot`,
  ].join("\n");
  const out = { stdout: `${text}\n` };
  if (__ENV.SUMMARY_JSON) out[__ENV.SUMMARY_JSON] = JSON.stringify(data, null, 2);
  return out;
}
