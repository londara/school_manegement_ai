// req: S1-T18 — the generator is deterministic, safe and fits the database rules.
import assert from "node:assert/strict";
import { test } from "node:test";
import { argon2id } from "hash-wasm";
import { GUARD, buildSql, lit, plan, rng } from "./lib.mjs";

const HASH = "$argon2id$v=19$m=19456,t=2,p=1$c2FsdHNhbHRzYWx0$aGFzaGhhc2hoYXNoaGFzaA";

test("same seed gives the same data; another seed differs", () => {
  assert.deepEqual(plan({ schools: 10, teachers: 3, seed: 7 }), plan({ schools: 10, teachers: 3, seed: 7 }));
  assert.notDeepEqual(plan({ schools: 10, teachers: 3, seed: 7 }).users, plan({ schools: 10, teachers: 3, seed: 8 }).users);
  const r = rng(1);
  for (let i = 0; i < 1000; i++) {
    const x = r();
    assert.ok(x >= 0 && x < 1);
  }
});

test("10 schools: director + admin + teachers each, plus district and province officers", () => {
  const d = plan({ schools: 10, teachers: 20, seed: 42 });
  assert.equal(d.schools.length, 10);
  assert.equal(d.districts.length, 10);           // provinces 01..10, one district each
  assert.equal(d.communes.length, 20);
  assert.equal(d.users.length, 10 * 22 + 10 + 10);
  assert.equal(d.roles.length, d.users.length);
  assert.equal(new Set(d.users.map((u) => u.username)).size, d.users.length);
  assert.ok(d.users.some((u) => u.username === "syn.s00001.director"));
});

test("names are Khmer, IDs and phones are clearly fake", () => {
  const d = plan({ schools: 30, teachers: 2, seed: 1 });
  for (const s of d.schools) {
    assert.match(s.emis, /^SYN-\d{6}$/);
    assert.match(s.kh, /[ក-៿]/);
    assert.match(s.phone, /^000 \d{6}$/);
  }
  for (const u of d.users) {
    assert.match(u.name, /^[ក-៿]+ [ក-៿]+$/);
    assert.match(u.phone, /^[+0-9 ]{6,20}$/);   // backend phone rule
    assert.ok(u.username.length <= 100 && /^[A-Za-z0-9._-]+$/.test(u.username));
  }
});

test("10,000 schools fit the location code rules and stay unique", () => {
  const d = plan({ schools: 10_000, teachers: 0, seed: 3 });
  assert.equal(d.schools.length, 10_000);
  assert.equal(new Set(d.schools.map((s) => s.emis)).size, 10_000);
  for (const x of d.districts) assert.match(x.code, /^\d{4}$/);    // DISTRICT_CODE in LocationImportService
  for (const x of d.communes) assert.match(x.code, /^\d{6}$/);     // COMMUNE_CODE
  assert.equal(new Set(d.districts.map((x) => x.code)).size, d.districts.length);
  assert.ok(d.districts.length <= 250);
  const perDistrict = Map.groupBy(d.schools, (s) => s.district);
  assert.ok(Math.max(...[...perDistrict.values()].map((v) => v.length)) <= 40);
});

test("SQL starts with the opt-in guard and runs in one transaction", () => {
  const sql = buildSql(plan({ schools: 2, teachers: 1, seed: 1 }), { passwordHash: HASH });
  assert.ok(sql.indexOf(GUARD) < sql.indexOf("begin;"));
  assert.match(GUARD, /sms\.synthetic_ok/);
  assert.match(GUARD, /prod/);
  assert.ok(sql.trimEnd().endsWith("commit;"));
  assert.match(sql, /on conflict \(username\) do nothing/);
  // one hash per user row, nothing else
  assert.equal(sql.split(HASH).length - 1, plan({ schools: 2, teachers: 1, seed: 1 }).users.length);
});

test("SQL literals escape quotes; bad input is refused", () => {
  assert.equal(lit("O'Neil"), "'O''Neil'");
  assert.equal(lit(null), "null");
  assert.throws(() => buildSql(plan({ schools: 1, teachers: 0, seed: 1 }), { passwordHash: "plain" }));
  assert.throws(() => plan({ schools: 0, teachers: 1, seed: 1 }));
  assert.throws(() => plan({ schools: 5, teachers: 999, seed: 1 }));
});

test("password hash is a standard Argon2id PHC string the backend can verify", async () => {
  const encoded = await argon2id({
    password: "example-pass", salt: new Uint8Array(16), parallelism: 1, iterations: 2,
    memorySize: 19456, hashLength: 32, outputType: "encoded",
  });
  assert.match(encoded, /^\$argon2id\$v=19\$m=19456,t=2,p=1\$[A-Za-z0-9+/]+\$[A-Za-z0-9+/]+$/);
});
