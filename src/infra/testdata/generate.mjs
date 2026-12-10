#!/usr/bin/env node
// req: S1-T18, S2-T14, S3-T10, S4-T02c, TEST-PLAN §8 — synthetic schools, users, classes and students for dev / staging / CI.
// See README.md.
//
//   SMS_SYNTH_PASSWORD=... node generate.mjs --schools 10 --teachers 20 --students 300 --seed 42 --out synthetic.sql
//
// The password is read from the environment (never a flag: flags end up in shell history) and stored only
// as one Argon2id hash shared by every synthetic user. The SQL is streamed to the file, so 10,000 schools
// with hundreds of students each never sit in memory as one string.
import { randomBytes } from "node:crypto";
import { createWriteStream } from "node:fs";
import { once } from "node:events";
import { parseArgs } from "node:util";
import { argon2id } from "hash-wasm";
import { plan, sqlParts } from "./lib.mjs";

const { values } = parseArgs({
  options: {
    schools: { type: "string", default: "10" },
    teachers: { type: "string", default: "20" },
    students: { type: "string", default: "0" },
    "classes-per-grade": { type: "string", default: "0" },
    year: { type: "string", default: "2025-2026" },
    "attendance-weeks": { type: "string", default: "0" },
    scores: { type: "boolean", default: false },
    parents: { type: "boolean", default: false },
    telegram: { type: "boolean", default: false },
    summary: { type: "boolean", default: false },
    seed: { type: "string", default: "42" },
    out: { type: "string" },
  },
});

const password = process.env.SMS_SYNTH_PASSWORD ?? "";
if (password.length < 8) {
  console.error("Set SMS_SYNTH_PASSWORD (at least 8 characters) — the password of every synthetic user.");
  process.exit(2);
}
if (!values.out) {
  console.error("--out <file.sql> is required");
  process.exit(2);
}

// Same algorithm as the backend (Argon2id); the backend reads the parameters from the hash itself.
const passwordHash = await argon2id({
  password,
  salt: randomBytes(16),
  parallelism: 1,
  iterations: 2,
  memorySize: 19456,
  hashLength: 32,
  outputType: "encoded",
});

const data = plan({
  schools: Number(values.schools),
  teachers: Number(values.teachers),
  students: Number(values.students),
  classesPerGrade: Number(values["classes-per-grade"]),
  year: values.year,
  attendanceWeeks: Number(values["attendance-weeks"]),
  scores: values.scores,
  parents: values.parents,
  telegram: values.telegram,
  summary: values.summary,
  seed: Number(values.seed),
});

const out = createWriteStream(values.out, { encoding: "utf8" });
let bytes = 0;
for (const part of sqlParts(data, { passwordHash })) {
  const chunk = `${part}\n\n`;
  bytes += Buffer.byteLength(chunk);
  if (!out.write(chunk)) await once(out, "drain");
}
out.end();
await once(out, "finish");

const students = data.people ? data.people.students * data.schools.length : 0;
console.log(
  `Wrote ${values.out} (${(bytes / 1024 / 1024).toFixed(1)} MB): ${data.districts.length} districts, ` +
    `${data.communes.length} communes, ${data.schools.length} schools, ${data.users.length} users` +
    (data.people ? `, classes ${data.people.classesPerGrade}/grade, up to ${students} students (year ${data.people.year})` +
      (data.people.attendanceWeeks ? `, attendance of ${data.people.attendanceWeeks} weeks` : "") +
      (data.people.scores ? ", scores of the December test and the semester 1 exam" : "") : "") +
    ".",
);
