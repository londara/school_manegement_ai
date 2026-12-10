// req: S1-T18, TEST-PLAN §8 (synthetic data only outside production; Khmer names, fake IDs),
//      NFR-PERF / NFR-SCALE (10,000-school staging data set)
// Pure functions: build the SQL for N synthetic schools with their staff (and, from Sprint 2, classes,
// students, guardians and enrollments — people.mjs). No I/O here (tested in lib.test.mjs, people.test.mjs).
import { attendanceSql } from "./attendance.mjs";
import { scoresSql } from "./scores.mjs";
import { peopleSql, schoolPeople, yearSql } from "./people.mjs";
import { summarySql } from "./summary.mjs";

/** Deterministic random numbers (mulberry32) so the same seed always gives the same data. */
export function rng(seed) {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

const pick = (rand, list) => list[Math.floor(rand() * list.length)];

// Common Khmer family and given names (no real public figures).
const FAMILY = ["សុខ", "ចាន់", "ហេង", "លី", "គឹម", "ស៊ុន", "ម៉ៅ", "ឈឹម", "ពេជ្រ", "សៀង", "ឡុង", "ទេព", "នួន", "ប៊ុន", "កែវ", "អ៊ុំ", "យឹម", "ផល", "ស្រី", "ម៉ម"];
const GIVEN = ["ដារា", "សុភា", "វណ្ណា", "ចន្ថា", "សុខា", "បុប្ផា", "រតនា", "វិចិត្រ", "សំណាង", "ពិសី", "ធីតា", "សុវណ្ណ", "មករា", "កញ្ញា", "ចរិយា", "វាសនា", "សុផល", "បញ្ញា", "រស្មី", "សិលា"];
// Nature words for school names (lotus, mango tree, river, ...).
const PLACES = ["ផ្កាឈូក", "ដើមស្វាយ", "មាត់ទន្លេ", "ភ្នំតូច", "ព្រែកថ្មី", "វាលស្រែ", "ដើមត្នោត", "បឹងធំ", "ស្ទឹងស", "ផ្កាម្លិះ"];
const KHMER_ZERO = 0x17e0;
const khmerDigits = (n) => String(n).replace(/[0-9]/g, (d) => String.fromCharCode(KHMER_ZERO + Number(d)));

/** School types: Khmer prefix, English label and the education level IDs taught (seed V50). */
const TYPES = [
  { kh: "សាលាបឋមសិក្សា", en: "Primary School", levels: [1] },
  { kh: "អនុវិទ្យាល័យ", en: "Lower Secondary School", levels: [2] },
  { kh: "វិទ្យាល័យ", en: "High School", levels: [2, 3] },
];

const PROVINCES = 25;          // seeded provinces 01..25
const MAX_DISTRICTS = 10;      // synthetic district codes PP90..PP99
const COMMUNES_PER_DISTRICT = 2;

export const ROLE = { PROVINCE_OFFICER: 3, DISTRICT_OFFICER: 4, SCHOOL_DIRECTOR: 5, SCHOOL_ADMIN: 6, TEACHER: 7, PARENT: 8 };

const pad = (n, w) => String(n).padStart(w, "0");
/** SQL string literal; single quotes doubled. Only generated text goes through here. */
export const lit = (v) => (v === null || v === undefined ? "null" : `'${String(v).replaceAll("'", "''")}'`);

/**
 * Plans the data: provinces → synthetic districts → communes → schools → users.
 * Schools are spread evenly over the 25 provinces and up to 10 synthetic districts each.
 */
export function plan({ schools, teachers, seed, students = 0, classesPerGrade = 0, year = "2025-2026", attendanceWeeks = 0, scores = false, parents = false, telegram = false, summary = false }) {
  if (!Number.isInteger(schools) || schools < 1 || schools > 100_000) throw new Error("schools must be 1..100000");
  if (!Number.isInteger(teachers) || teachers < 0 || teachers > 200) throw new Error("teachers must be 0..200");
  if (!Number.isInteger(students) || students < 0 || students > 2000) throw new Error("students must be 0..2000");
  if (!Number.isInteger(classesPerGrade) || classesPerGrade < 0 || classesPerGrade > 10) {
    throw new Error("classesPerGrade must be 0..10");
  }
  if (!Number.isInteger(attendanceWeeks) || attendanceWeeks < 0 || attendanceWeeks > 52) {
    throw new Error("attendanceWeeks must be 0..52");
  }
  if (typeof scores !== "boolean") throw new Error("scores must be true or false");
  if (typeof parents !== "boolean") throw new Error("parents must be true or false");
  if (typeof telegram !== "boolean") throw new Error("telegram must be true or false");
  if (telegram && !parents) throw new Error("--telegram needs --parents");
  if (typeof summary !== "boolean") throw new Error("summary must be true or false");
  const perGrade = students > 0 ? Math.max(1, classesPerGrade) : classesPerGrade;
  const rand = rng(seed);
  const perProvince = Math.ceil(schools / PROVINCES);
  const districtsPerProvince = Math.min(MAX_DISTRICTS, Math.max(1, Math.ceil(perProvince / 40)));

  const districts = new Map();
  const communes = [];
  const schoolRows = [];
  const users = [];
  const roles = [];
  const person = () => `${pick(rand, FAMILY)} ${pick(rand, GIVEN)}`;
  const phone = () => `000 ${pad(Math.floor(rand() * 1_000_000), 6)}`;   // 000 prefix: never a real number

  for (let i = 1; i <= schools; i++) {
    const p = ((i - 1) % PROVINCES) + 1;
    const d = Math.floor((i - 1) / PROVINCES) % districtsPerProvince;
    const pCode = pad(p, 2);
    const dCode = `${pCode}${90 + d}`;
    if (!districts.has(dCode)) {
      districts.set(dCode, { code: dCode, province: pCode, kh: `ស្រុកសាកល្បង ${khmerDigits(pCode)}-${khmerDigits(d + 1)}`, en: `Synthetic District ${pCode}-${d + 1}` });
      for (let c = 0; c < COMMUNES_PER_DISTRICT; c++) {
        communes.push({ code: `${dCode}${90 + c}`, district: dCode, kh: `ឃុំសាកល្បង ${khmerDigits(c + 1)}`, en: `Synthetic Commune ${c + 1}` });
      }
    }
    const type = TYPES[(i - 1) % TYPES.length];
    const emis = `SYN-${pad(i, 6)}`;
    schoolRows.push({
      emis,
      kh: `${type.kh}${pick(rand, PLACES)} ${khmerDigits(pad(i, 5))}`,
      en: `SYN ${type.en} ${pad(i, 5)}`,
      district: dCode,
      commune: `${dCode}${90 + (i % COMMUNES_PER_DISTRICT)}`,
      phone: phone(),
      levels: type.levels,
    });
    const s = `syn.s${pad(i, 5)}`;
    users.push({ username: `${s}.director`, name: person(), phone: phone() });
    roles.push({ username: `${s}.director`, role: ROLE.SCHOOL_DIRECTOR, scope: "SCHOOL", school: emis });
    users.push({ username: `${s}.admin`, name: person(), phone: phone() });
    roles.push({ username: `${s}.admin`, role: ROLE.SCHOOL_ADMIN, scope: "SCHOOL", school: emis });
    for (let t = 1; t <= teachers; t++) {
      const username = `${s}.t${pad(t, 3)}`;
      users.push({ username, name: person(), phone: phone() });
      roles.push({ username, role: ROLE.TEACHER, scope: "SCHOOL", school: emis });
    }
  }
  for (const d of districts.values()) {
    const username = `syn.d${d.code}.officer`;
    users.push({ username, name: person(), phone: phone() });
    roles.push({ username, role: ROLE.DISTRICT_OFFICER, scope: "DISTRICT", district: d.code });
  }
  for (const pCode of new Set([...districts.values()].map((d) => d.province))) {
    const username = `syn.p${pCode}.officer`;
    users.push({ username, name: person(), phone: phone() });
    roles.push({ username, role: ROLE.PROVINCE_OFFICER, scope: "PROVINCE", province: pCode });
  }
  const people = perGrade > 0 ? { seed, teachers, students, classesPerGrade: perGrade, year, attendanceWeeks, scores, parents, telegram } : null;
  return { districts: [...districts.values()], communes, schools: schoolRows, users, roles, people, summary: summary ? { year } : null };
}

function* batches(rows, size) {
  for (let i = 0; i < rows.length; i += size) yield rows.slice(i, i + size);
}

/** Opt-in guard: the script runs only where the operator said so, and never on a "prod" database. */
export const GUARD = `do $guard$
begin
  if coalesce(current_setting('sms.synthetic_ok', true), '') <> 'yes' then
    raise exception 'Synthetic data refused: run with PGOPTIONS="-c sms.synthetic_ok=yes" (never on production)';
  end if;
  if current_database() ~* 'prod' then
    raise exception 'Synthetic data refused on database %', current_database();
  end if;
end
$guard$;`;

/**
 * SQL that loads the plan in one transaction. Safe to run twice (existing rows are kept).
 * Load as the table owner (sms_owner): it is not subject to row-level security.
 */
export function* sqlParts(data, { passwordHash, batchSize = 500, peopleBatch = 20 }) {
  if (!/^\$argon2id\$/.test(passwordHash ?? "")) throw new Error("passwordHash must be an Argon2id PHC string");
  yield "-- Synthetic data (S1-T18, S2-T14). Generated — do not edit. Never load into production (TEST-PLAN §8).";
  yield GUARD;
  yield "begin;";
  for (const b of batches(data.districts, batchSize)) {
    yield (`insert into districts (province_id, code, name_kh, name_en)
select p.id, v.code, v.kh, v.en from (values
${b.map((d) => `(${lit(d.province)}, ${lit(d.code)}, ${lit(d.kh)}, ${lit(d.en)})`).join(",\n")}
) v(pcode, code, kh, en) join provinces p on p.code = v.pcode
on conflict (code) do nothing;`);
  }
  for (const b of batches(data.communes, batchSize)) {
    yield (`insert into communes (district_id, code, name_kh, name_en)
select d.id, v.code, v.kh, v.en from (values
${b.map((c) => `(${lit(c.district)}, ${lit(c.code)}, ${lit(c.kh)}, ${lit(c.en)})`).join(",\n")}
) v(dcode, code, kh, en) join districts d on d.code = v.dcode
on conflict (code) do nothing;`);
  }
  for (const b of batches(data.schools, batchSize)) {
    yield (`insert into schools (emis_code, name_kh, name_en, district_id, commune_id, phone)
select v.emis, v.kh, v.en, d.id, c.id, v.phone from (values
${b.map((s) => `(${lit(s.emis)}, ${lit(s.kh)}, ${lit(s.en)}, ${lit(s.district)}, ${lit(s.commune)}, ${lit(s.phone)})`).join(",\n")}
) v(emis, kh, en, dcode, ccode, phone)
join districts d on d.code = v.dcode join communes c on c.code = v.ccode
on conflict (emis_code) do nothing;`);
    const levels = b.flatMap((s) => s.levels.map((l) => `(${lit(s.emis)}, ${l})`));
    yield (`insert into school_levels (school_id, level_id)
select s.id, v.level from (values
${levels.join(",\n")}
) v(emis, level) join schools s on s.emis_code = v.emis
on conflict do nothing;`);
  }
  const hash = lit(passwordHash);
  for (const b of batches(data.users, batchSize)) {
    yield (`insert into users (username, password_hash, display_name, phone, preferred_language, must_change_password, password_changed_at)
values
${b.map((u) => `(${lit(u.username)}, ${hash}, ${lit(u.name)}, ${lit(u.phone)}, 'km', false, now())`).join(",\n")}
on conflict (username) do nothing;`);
  }
  for (const b of batches(data.roles, batchSize)) {
    yield (`insert into user_roles (user_id, role_id, scope_type, school_id, district_id, province_id)
select u.id, v.role, v.scope, s.id, d.id, p.id from (values
${b.map((r) => `(${lit(r.username)}, ${r.role}, ${lit(r.scope)}, ${lit(r.school)}, ${lit(r.district)}, ${lit(r.province)})`).join(",\n")}
) v(username, role, scope, emis, dcode, pcode)
join users u on u.username = v.username
left join schools s on s.emis_code = v.emis
left join districts d on d.code = v.dcode
left join provinces p on p.code = v.pcode
where not exists (select 1 from user_roles x where x.user_id = u.id and x.role_id = v.role);`);
  }
  if (data.people) {
    // Sprint 2: academic year, staff records, classes, students, guardians, enrollments — school by school
    yield yearSql(data.people.year);
    const users = new Map(data.users.map((u) => [u.username, u]));
    for (let i = 0; i < data.schools.length; i += peopleBatch) {
      const batch = data.schools.slice(i, i + peopleBatch)
        .map((school, k) => ({ school, people: schoolPeople(school, i + k + 1, users, data.people) }));
      yield* peopleSql(batch, data.people.year, hash);
    }
    // Sprint 3: attendance history of the weeks before today (S3-T10)
    yield* attendanceSql(data.people.year, data.people.attendanceWeeks ?? 0);
    // Sprint 4: the December test and the semester 1 exam (S4-T02c)
    yield* scoresSql(data.people.year, data.people.scores ?? false);
  }
  if (data.summary) {
    // Sprint 7: report summary rows, so the dashboards can be read at 10,000 schools (S7-T12)
    if (!data.people) yield yearSql(data.summary.year);
    yield summarySql(data.summary.year);
  }
  yield "commit;";
}

/** The whole SQL as one string (small data sets and tests; large ones stream sqlParts to a file). */
export function buildSql(data, options) {
  return [...sqlParts(data, options)].join("\n\n") + "\n\n";
}
