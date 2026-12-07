# School Management System — Frontend

Web app for school directors, admin staff, teachers and education officers (Khmer first, English second;
phone-first for teachers). It talks only to the backend API in [`src/backend`](../backend/README.md).

Next.js 16.5 (App Router, Cache Components) · React 19 · TypeScript · Tailwind CSS 4 · shadcn/ui · next-intl ·
TanStack Query 5 · react-hook-form + zod · Vitest · Playwright

- Screens and menus: [PROJECT-PROPOSAL §5](../../docs/planning/PROJECT-PROPOSAL.md) · API: [API_REQUIREMENTS](../../docs/plans/API_REQUIREMENTS.md) · login / cookies: [ADR-006](../../docs/design/adr/ADR-006-authentication-channels.md)

---

## 1. Quick start

Requirements: **Node 26** and **pnpm** (version pinned in `package.json` → `packageManager`). The backend must run on
`http://localhost:8080` (see the backend README).

```bash
pnpm install
pnpm dev          # http://localhost:3000
```

The browser only talks to `localhost:3000`; Next.js forwards `/api/*` to the backend (`BACKEND_URL`, default
`http://localhost:8080`). This keeps the HttpOnly login cookies first-party — never call the backend port directly
from the browser.

Log in with the first super admin (`APP_BOOTSTRAP_ADMIN_USERNAME` / `_PASSWORD` given to the backend) or a synthetic
user (`syn.s00001.director`, see `src/infra/testdata`).

| Script | What it does |
|---|---|
| `pnpm dev` | Development server with hot reload |
| `pnpm build` | Production build (`output: "standalone"` for the container image) |
| `pnpm typecheck` | TypeScript check |
| `pnpm lint` | ESLint (React 19 / React Compiler rules) |
| `pnpm test` | Unit and component tests (Vitest) |
| `pnpm test:coverage` | Tests + coverage gate (lines ≥ 80 %, branches ≥ 70 %) |
| `pnpm e2e` | Playwright end-to-end tests against a running stack (CI) |

---

## 2. Folder layout

| Path | Contents |
|---|---|
| `src/app/login`, `src/app/change-password` | Public pages: login, forced first-login password change |
| `src/app/(app)/` | Pages behind login; `layout.tsx` adds the app shell (sidebar menu, user menu) |
| `src/app/(app)/schools`, `users`, `settings/roles`, `settings/locations`, `me` | Sprint 1: schools, users and roles, locations, my profile / devices |
| `src/app/(app)/settings/academic` | Academic setup: years, semesters, tests, subjects, curriculum, mention bands |
| `src/app/(app)/staff`, `students` | Lists, forms, detail pages, guardians, Excel import |
| `src/app/(app)/classes`, `teaching` | Classes (enroll, move, drop out, teachers) and the teacher home "My classes" |
| `src/app/(app)/soon/[feature]` | Placeholder for menu items of later sprints |
| `src/components/ui` | shadcn/ui building blocks (do not put business logic here) |
| `src/components/app` | Shared app pieces: shell, page header, dialogs, school picker, status badges, school form, role fields |
| `src/components/academic`, `people`, `classes` | Screen components per area (with their tests) |
| `src/hooks` | `use-me` (current user), `use-reference` (places, paging, debounce), `use-academic` (years, grades, subjects), `use-jobs` (uploads, job polling) |
| `src/lib` | `api.ts` (fetch client), `errors.ts`, `menu.ts` (role-based menu), `khmer.ts` (digits, dates), `form-values.ts`, `rules.ts`, `types.ts` (API types) |
| `src/messages` | Texts: `km.json` / `en.json` (base) + `km/*.json`, `en/*.json` per area, merged in `index.ts` |
| `src/test` | Test setup and helpers (`renderWithProviders`, `routeFetch`, `json`) |
| `e2e` | Playwright tests and helpers (incl. a small .xlsx builder) |

Pages are thin `"use client"` wrappers; the work happens in components. Each source file starts with a `// req:`
comment naming the requirement IDs it implements.

---

## 3. How things work

### Talking to the API — `src/lib/api.ts`

```ts
const school = await api<School>(`/api/v1/schools/${id}`);
await api(`/api/v1/schools/${id}`, { method: "PATCH", body: { version, nameEn } });
await api<StoredFile>("/api/v1/files/uploads", { method: "POST", form });   // file upload
```

- Sends cookies, the CSRF header on POST / PUT / PATCH / DELETE, and `Accept-Language` (server messages come back in
  the user's language).
- On `TOKEN_EXPIRED` it refreshes the session once and retries. `LOGIN_REQUIRED` codes send the user to
  `/login?next=…`; `PASSWORD_CHANGE_REQUIRED` to `/change-password` (handled globally in `providers.tsx`).
- Errors are `ApiError` with `code`, a ready-to-show `message`, `requestId` and field `errors[]`. **Decide by `code`,
  never by message text.** Show errors with `toastError(e, t)` or put field errors on the form with
  `applyServerErrors(e, form.setError, FIELDS, t)`.

### Data loading — TanStack Query

- Reads use `useQuery` / `usePaged` (keyset "load more", no page numbers). Reference data is cached for an hour.
- After a save, invalidate the related query keys (for example `ACADEMIC_KEYS` in `use-academic.ts`).
- Edits send the `version` the user saw and only the changed fields (`changed()` in `form-values.ts`); on
  `VERSION_CONFLICT` reload the record.
- Creates send a new `Idempotency-Key` per submit (`newIdempotencyKey()`).

### Forms — react-hook-form + zod

Validation rules mirror the backend (phone, username, password length in `rules.ts`). Inputs accept Khmer digits:
`clean()` turns them into Western digits before sending.

### Which school a page works on — `components/app/school-choice.tsx`

School staff always work on their own school (from their role). Nationwide users (super admin, officers) pick one
with `<SchoolChoice />`; the choice is kept in the URL as `?school=` (`useSchoolId()`, `useSchoolHref()` keeps it on
links).

### Menus and permissions — `src/lib/menu.ts`

The sidebar shows only what the user's permissions and roles allow (`menuFor(me)`); buttons are hidden with
`can(me, "STUDENT_EDIT")`. This is convenience only — the backend enforces every permission and answers 404 for
other schools' records.

### Khmer and English

- All texts are in `src/messages`. Use `useTranslations()`; never hard-code text in components.
- Add a key to **both** `km` and `en` (a test fails when the keys differ or a text is empty).
- Khmer screens show numbers and dates with Khmer digits ០–៩: use `formatNumber` and the date helpers in
  `lib/khmer.ts`.
- The language is remembered on the device and saved to the user's profile (`PATCH /me`).

### Background jobs (Excel import)

`ImportPanel` (`components/people/import-panel.tsx`): download the template → `uploadFile()` → start the import →
`useJob(jobId)` polls every second → show the counts, or the error and a "Download error report" button
(`downloadFile(resultFileId)`, a short-lived signed link). If any row is wrong, nothing is imported.

### Phone-first

Teachers use cheap Android phones. Design for 360 px first: tables hide minor columns (`hidden sm:table-cell`) and
move values under the name, dialogs instead of side panels, large touch targets. The teacher home (`/teaching`) is
built as one column of large cards.

### Security headers

`next.config.ts` sets CSP, `X-Frame-Options: DENY`, no referrer leaks and no camera / microphone / location access
on every page.

---

## 4. Tests

```bash
pnpm test                                   # all unit + component tests
pnpm vitest run src/components/classes      # one folder
pnpm test:coverage                          # with the coverage gate (HTML report in coverage/)
```

- Component tests render with real messages and providers: `renderWithProviders(<Thing />, "km")`.
- Stub the API with `routeFetch([["GET", "/api/v1/me", () => json(200, ME)], …])`; an unexpected call fails the
  test. Mock `next/navigation` per test file (see `components/app/school-form.test.tsx`).
- Coverage counts `src/lib`, `src/hooks`, `src/components/{app,academic,people,classes}` and the login page — add
  new component folders to `vitest.config.mts`.

**End-to-end (Playwright, runs in CI):** desktop Chrome and Android (Pixel 7) emulation against the real stack.
It covers login, the forced password change, the role-based menu and language switch, and "import 300 students → class →
teacher home". Needed variables: `E2E_BASE_URL`, `E2E_ADMIN_USERNAME`, `E2E_ADMIN_PASSWORD`, `E2E_SYNTH_PASSWORD`
(CI sets them with throw-away values and loads synthetic data first).

---

## 5. Adding a screen — checklist

1. Types for the API responses in `src/lib/types.ts` (IDs are strings).
2. Component in `src/components/<area>/`, page wrapper in `src/app/(app)/<route>/page.tsx`.
3. Texts in `src/messages/km/<area>.json` and `en/<area>.json` (same keys).
4. Hide write controls without the permission; handle loading, empty, error and `VERSION_CONFLICT`.
5. Check it at 360 px width and in Khmer.
6. Component tests (happy path, server error codes, read-only), then `pnpm typecheck && pnpm lint && pnpm test:coverage`.
7. Menu entry in `src/lib/menu.ts` if the screen needs one (+ `nav.*` text).

---

## 6. Build and deploy

`pnpm build` produces `.next/standalone/server.js`. The container image (`Dockerfile`) copies `public/` and
`.next/static` next to it and runs it as the `node` user. On servers the ingress sends `/api` straight to the
backend and everything else to this app (ADR-008), so the image needs no backend address.
