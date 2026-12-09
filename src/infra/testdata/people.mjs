// req: S2-T14, TEST-PLAN §8 — synthetic classes, staff records, students, guardians and enrollments.
// Generated school by school from a per-school seed so 10,000 schools × hundreds of students stream to the
// SQL file without holding millions of rows in memory. Pure functions (tested in people.test.mjs).
import { lit, rng, ROLE } from "./lib.mjs";

const pick = (rand, list) => list[Math.floor(rand() * list.length)];
const pad = (n, w) => String(n).padStart(w, "0");

const FAMILY = ["សុខ", "ចាន់", "ហេង", "លី", "គឹម", "ស៊ុន", "ម៉ៅ", "ឈឹម", "ពេជ្រ", "សៀង", "ឡុង", "ទេព", "នួន", "ប៊ុន", "កែវ", "អ៊ុំ", "យឹម", "ផល", "ម៉ម", "សំ"];
const BOYS = ["ដារា", "វណ្ណា", "សុខា", "វិចិត្រ", "សំណាង", "សុវណ្ណ", "មករា", "សុផល", "បញ្ញា", "សិលា"];
const GIRLS = ["សុភា", "ចន្ថា", "បុប្ផា", "រតនា", "ពិសី", "ធីតា", "កញ្ញា", "ចរិយា", "វាសនា", "រស្មី"];
const LETTERS = "ABCDEFGHIJ";
/** Grades taught per education level (seed V50). */
const GRADES = { 1: [1, 2, 3, 4, 5, 6], 2: [7, 8, 9], 3: [10, 11, 12] };

/** First day (1 November) and last day (31 August) of a year named "2025-2026". */
export function yearDates(name) {
  const m = /^(\d{4})-(\d{4})$/.exec(name ?? "");
  if (!m || Number(m[2]) !== Number(m[1]) + 1) throw new Error("year must look like 2025-2026");
  return { start: `${m[1]}-11-01`, end: `${m[2]}-08-31`, first: Number(m[1]) };
}

/**
 * Classes, staff, students and guardians of one school (index i, 1-based), deterministic for the seed.
 * @param school one school from plan()
 * @param i      school number (1-based)
 * @param users  username → { name, phone } of plan().users
 * @param opt    { seed, teachers, students, classesPerGrade, year }
 */
export function schoolPeople(school, i, users, opt) {
  const rand = rng(opt.seed * 100_003 + i);
  const s = `syn.s${pad(i, 5)}`;
  const { first } = yearDates(opt.year);
  const staff = [
    { code: `SYN-${pad(i, 6)}-D`, username: `${s}.director`, position: "DIRECTOR" },
    { code: `SYN-${pad(i, 6)}-A`, username: `${s}.admin`, position: "ADMIN_STAFF" },
  ];
  for (let t = 1; t <= opt.teachers; t++) {
    staff.push({ code: `SYN-${pad(i, 6)}-T${pad(t, 3)}`, username: `${s}.t${pad(t, 3)}`, position: "TEACHER" });
  }
  for (const st of staff) {
    const u = users.get(st.username);
    st.name = u?.name ?? `${pick(rand, FAMILY)} ${pick(rand, BOYS)}`;
    st.phone = u?.phone ?? null;
  }
  const teachers = staff.filter((x) => x.position === "TEACHER");

  const classes = [];
  for (const level of school.levels) {
    for (const grade of GRADES[level]) {
      for (let k = 0; k < opt.classesPerGrade; k++) {
        classes.push({
          name: `${grade}${LETTERS[k]}`,
          grade,
          track: grade >= 10 ? (k % 2) + 1 : null,        // EXT-003: grades 10–12 need a track
          homeroom: teachers.length ? teachers[classes.length % teachers.length].code : null,
        });
      }
    }
  }

  const students = [];
  const guardians = [];
  for (let j = 1; j <= opt.students && classes.length; j++) {
    const cls = classes[(j - 1) % classes.length];
    const girl = rand() < 0.5;
    const family = pick(rand, FAMILY);
    // every fourth student is the younger sibling of the previous one: same guardian
    const sibling = j % 4 === 0 && guardians.length > 0;
    if (!sibling) {
      guardians.push({
        key: `SYN-G-${pad(i, 6)}-${pad(guardians.length + 1, 4)}`,
        // S5-T02: a parent login per guardian (syn.s00001.p0001), only with --parents
        username: opt.parents ? `${s}.p${pad(guardians.length + 1, 4)}` : null,
        // S6-T02: every second parent is linked to a mock Telegram chat (--telegram); the others stay unlinked so
        // linking can be tested too. Chat IDs 8xxxxxxxxxxx are fake and unique per school and guardian.
        chat: opt.parents && opt.telegram && guardians.length % 2 === 0
          ? 800_000_000_000 + i * 10_000 + guardians.length + 1 : null,
        name: `${family} ${pick(rand, rand() < 0.5 ? BOYS : GIRLS)}`,
        gender: rand() < 0.5 ? "M" : "F",
        phone: `000 ${pad(Math.floor(rand() * 1_000_000), 6)}`,
      });
    }
    const guardian = guardians[guardians.length - 1];
    const birthYear = first - (cls.grade + 6);
    students.push({
      code: `SYN${pad(i, 6)}${pad(j, 4)}`,
      name: `${family} ${pick(rand, girl ? GIRLS : BOYS)}`,
      gender: girl ? "F" : "M",
      dob: `${birthYear}-${pad(1 + Math.floor(rand() * 12), 2)}-${pad(1 + Math.floor(rand() * 28), 2)}`,
      className: cls.name,
      guardian: guardian.key,
      relationship: guardian.gender === "M" ? "FATHER" : "MOTHER",
    });
  }
  return { staff, classes, students, guardians };
}

/** SQL for the academic year: created once; made current only when no year is current yet. */
export function yearSql(year) {
  const { start, end } = yearDates(year);
  return `insert into academic_years (name, start_date, end_date)
values (${lit(year)}, date ${lit(start)}, date ${lit(end)})
on conflict (name) do nothing;

update academic_years set is_current = true
where name = ${lit(year)} and not exists (select 1 from academic_years where is_current);

-- the year's partitions: attendance, score sheets, scores, results (V68, V70); safe to run again
select ensure_year_partitions(id) from academic_years where name = ${lit(year)};`;
}

const num = (v) => (v === null || v === undefined ? "null::int" : String(Number(v)));

/**
 * SQL for a batch of schools' people. Every statement is safe to run twice (unique keys / not exists).
 * @param batch [{ school, people }] where people = schoolPeople(...)
 * @param year  academic year name
 * @param hash  SQL literal of the shared password hash (parent logins, --parents)
 */
export function* peopleSql(batch, year, hash = null) {
  const { start } = yearDates(year);
  const yearId = `(select id from academic_years where name = ${lit(year)})`;
  const staff = batch.flatMap(({ school, people }) => people.staff.map((x) => ({ ...x, emis: school.emis })));
  if (staff.length) {
    yield `insert into staff (registered_school_id, staff_code, name_kh, phone, user_id)
select s.id, v.code, v.kh, v.phone, u.id from (values
${staff.map((x) => `(${lit(x.emis)}, ${lit(x.code)}, ${lit(x.name)}, ${lit(x.phone)}, ${lit(x.username)})`).join(",\n")}
) v(emis, code, kh, phone, username)
join schools s on s.emis_code = v.emis left join users u on u.username = v.username
on conflict do nothing;`;
    yield `insert into school_staff (school_id, staff_id, position, start_date)
select st.registered_school_id, st.id, v.pos, date ${lit(start)} from (values
${staff.map((x) => `(${lit(x.code)}, ${lit(x.position)})`).join(",\n")}
) v(code, pos) join staff st on st.staff_code = v.code
where not exists (select 1 from school_staff x where x.staff_id = st.id and x.end_date is null);`;
  }
  const classes = batch.flatMap(({ school, people }) => people.classes.map((c) => ({ ...c, emis: school.emis })));
  if (classes.length) {
    yield `insert into classes (school_id, academic_year_id, grade_id, track_id, name, homeroom_staff_id)
select s.id, ${yearId}, v.grade, v.track, v.name, st.id from (values
${classes.map((c) => `(${lit(c.emis)}, ${c.grade}, ${num(c.track)}, ${lit(c.name)}, ${lit(c.homeroom)})`).join(",\n")}
) v(emis, grade, track, name, scode)
join schools s on s.emis_code = v.emis left join staff st on st.staff_code = v.scode
on conflict do nothing;`;
  }
  const guardians = batch.flatMap(({ school, people }) => people.guardians.map((g) => ({ ...g, emis: school.emis })));
  if (guardians.length) {
    // the synthetic key goes into name_latin (a visible marker and the link to the student below)
    yield `insert into guardians (name_kh, name_latin, gender, phone, registered_school_id)
select v.kh, v.gkey, v.g, v.phone, s.id from (values
${guardians.map((g) => `(${lit(g.emis)}, ${lit(g.key)}, ${lit(g.name)}, ${lit(g.gender)}, ${lit(g.phone)})`).join(",\n")}
) v(emis, gkey, kh, g, phone)
join schools s on s.emis_code = v.emis
where not exists (select 1 from guardians x where x.name_latin = v.gkey);`;
    const parents = guardians.filter((g) => g.username);
    if (parents.length) {
      if (!hash) throw new Error("parent logins need the password hash");
      // S5-T02: parent logins (role PARENT, scope SELF) linked to their guardian record
      yield `insert into users (username, password_hash, display_name, phone, preferred_language, must_change_password, password_changed_at)
values
${parents.map((g) => `(${lit(g.username)}, ${hash}, ${lit(g.name)}, ${lit(g.phone)}, 'km', false, now())`).join(",\n")}
on conflict (username) do nothing;`;
      yield `insert into user_roles (user_id, role_id, scope_type)
select u.id, ${ROLE.PARENT}, 'SELF' from users u
where u.username in (${parents.map((g) => lit(g.username)).join(", ")})
  and not exists (select 1 from user_roles x where x.user_id = u.id and x.role_id = ${ROLE.PARENT});`;
      yield `update guardians g set user_id = u.id from (values
${parents.map((g) => `(${lit(g.key)}, ${lit(g.username)})`).join(",\n")}
) v(gkey, username) join users u on u.username = v.username
where g.name_latin = v.gkey and g.user_id is null;`;
      const linked = parents.filter((g) => g.chat);
      if (linked.length) {
        // S6-T02: linked to the mock Bot API (bot 1); never changes a login that already has a chat
        yield `update users u set telegram_chat_id = v.chat, telegram_linked_at = now() from (values
${linked.map((g) => `(${lit(g.username)}, ${g.chat})`).join(",\n")}
) v(username, chat)
where u.username = v.username and u.telegram_chat_id is null
  and not exists (select 1 from users x where x.telegram_chat_id = v.chat);`;
      }
    }
  }
  if (batch.some(({ people }) => people.guardians.some((g) => g.chat))) {
    // S6-T02: one announcement to the parents of each school, by its director (once)
    const schools = batch.filter(({ people }) => people.guardians.some((g) => g.chat)).map(({ school, people }) => ({
      emis: school.emis,
      director: people.staff.find((x) => x.position === "DIRECTOR").username,
    }));
    yield `insert into announcements (school_id, audience, title, body, created_by)
select s.id, 'PARENTS', 'ការប្រជុំមាតាបិតា (សាកល្បង)', 'សូមអញ្ជើញមាតាបិតាចូលរួមការប្រជុំនៅថ្ងៃសៅរ៍។ — Synthetic announcement.', u.id
from (values ${schools.map((x) => `(${lit(x.emis)}, ${lit(x.director)})`).join(", ")}) v(emis, director)
join schools s on s.emis_code = v.emis
join users u on u.username = v.director
where not exists (select 1 from announcements a where a.school_id = s.id and a.title = 'ការប្រជុំមាតាបិតា (សាកល្បង)');`;
  }
  const students = batch.flatMap(({ school, people }) => people.students.map((x) => ({ ...x, emis: school.emis })));
  if (students.length) {
    yield `insert into students (student_code, school_id, name_kh, gender, date_of_birth)
select v.code, s.id, v.kh, v.g, cast(v.dob as date) from (values
${students.map((x) => `(${lit(x.emis)}, ${lit(x.code)}, ${lit(x.name)}, ${lit(x.gender)}, ${lit(x.dob)})`).join(",\n")}
) v(emis, code, kh, g, dob)
join schools s on s.emis_code = v.emis
on conflict (student_code) do nothing;`;
    yield `insert into student_guardians (student_id, guardian_id, relationship, is_primary)
select st.id, g.id, v.rel, true from (values
${students.map((x) => `(${lit(x.code)}, ${lit(x.guardian)}, ${lit(x.relationship)})`).join(",\n")}
) v(code, gkey, rel)
join students st on st.student_code = v.code join guardians g on g.name_latin = v.gkey
on conflict do nothing;`;
    yield `insert into enrollments (student_id, class_id, school_id, enrolled_on)
select st.id, c.id, c.school_id, date ${lit(start)} from (values
${students.map((x) => `(${lit(x.code)}, ${lit(x.className)})`).join(",\n")}
) v(code, cname)
join students st on st.student_code = v.code
join classes c on c.school_id = st.school_id and c.academic_year_id = ${yearId} and c.name = v.cname
on conflict do nothing;`;
  }
}
