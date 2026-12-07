# Database Design: School Management System (Cambodian Public Schools)

| | |
|---|---|
| **Version** | 0.1 (draft for review) |
| **Database** | PostgreSQL |
| **Levels covered** | Primary (grades 1–6), Lower Secondary (7–9), Upper Secondary (10–12) |
| **Target scale** | Up to **10,000 schools**, ~3 million students, ~100,000 staff |
| **Status** | Design only. No SQL has been written yet. |

> Items marked ⚠️ must be confirmed with a real school or current MoEYS guidance before building.

---

## 1. Design Principles

1. **One system for all three levels.** Rules that differ by level (subjects, max scores, coefficients, mentions) are stored as **data**, not hard-coded. When MoEYS changes a rule, an admin changes a setting instead of the code.
2. **Many schools from day one.** Every school-owned record links to a `school_id`. This allows district and provincial reporting later, while the pilot runs in one school.
3. **One student record for life.** A student keeps the same record when moving from grade 6 → 7 or changing school. Each year is a new *enrollment*.
4. **Keep history.** Never overwrite past years. Classes, enrollments and results all belong to an academic year.
5. **Khmer first.** Names are stored in Khmer (`name_kh`) with an optional Latin/English version.
6. **Scoped permissions.** A role is given for a specific school, district or province.
7. **Built for national scale.** The biggest tables are partitioned by academic year and carry `school_id` directly, so 10,000 schools stay fast. See [Section 8](#8-designed-for-10000-schools).

---

## 2. Module Overview

| # | Module | Tables |
|---|---|---|
| 1 | Locations | `provinces`, `districts`, `communes` |
| 2 | Education structure | `education_levels`, `grades`, `tracks` |
| 3 | Schools | `schools`, `school_levels` |
| 4 | Users, login and permissions | `users`, `roles`, `user_roles`, `permissions`, `role_permissions`, `user_sessions`, `verification_codes`, `login_history` |
| 5 | People | `staff`, `school_staff`, `students`, `guardians`, `student_guardians` |
| 6 | Academic calendar | `academic_years`, `semesters`, `assessment_periods` |
| 7 | Curriculum settings | `subjects`, `curriculum_subjects`, `mention_rules` |
| 8 | Classes | `classes`, `enrollments`, `teaching_assignments` |
| 9 | Attendance | `attendance_sessions`, `attendance_records` |
| 10 | Scores and results | `scores`, `student_results`, `national_exam_results` |
| 11 | Scholarships | `scholarships`, `student_scholarships` |
| 12 | Communication | `announcements`, `notifications` |
| 13 | Student history | `student_transfers`, `student_certificates`, `prior_education_records` (+ view `v_student_history`) |
| 14 | Audit | `audit_logs` |

---

## 3. Database Structure Drawing

### 3.1 Simple Overview

This plain-text drawing shows correctly in any editor.

```
                    ┌──────────────────────── LOCATIONS ────────────────────────┐
                    │   provinces ──< districts ──< communes                    │
                    └──────────────────────┬────────────────────────────────────┘
                                           │
  ┌──── EDUCATION STRUCTURE ────┐          ▼                     ┌──── USERS & PERMISSIONS ────┐
  │ education_levels            │      ┌────────┐                │ users ──< user_roles >── roles
  │   ├──< grades (1–12)        │◄─────│ schools│◄───────────────│   (role scoped to school /  │
  │   └──< school_levels >──────┼──────│        │                │    district / province)     │
  │ tracks (science / social)   │      └───┬────┘                └──────────────┬──────────────┘
  └─────────────┬───────────────┘          │                                    │ login
                │                          │                                    ▼
                │                          │            ┌──────────────── PEOPLE ──────────────────┐
                │                          ├──────────< │ school_staff >── staff (teachers)         │
                │                          │            │ students ──< student_guardians >── guardians
                │                          │            └───────┬───────────────────┬───────────────┘
                │                          │                    │                   │
  ┌──── ACADEMIC CALENDAR ──────┐          ▼                    │                   │
  │ academic_years              │     ┌─────────┐               │                   │
  │   ├──< semesters            │────►│ classes │◄── homeroom ──┼───────────────────┘
  │   │     └──< assessment_    │     │ grade,  │    teacher    │
  │   │          periods        │     │ shift,  │──< teaching_assignments >── subjects
  │   └──< curriculum_subjects ─┼──┐  │ track   │       (who teaches what)
  │        (max score, coef.)   │  │  └────┬────┘               │
  │   └──< mention_rules        │  │       │                    │
  └─────────────────────────────┘  │       ▼                    │
                                   │  ┌─────────────┐           │
                                   │  │ enrollments │◄──────────┘  (student in a class for a year)
                                   │  └──────┬──────┘
                                   │         │
                 ┌─────────────────┼─────────┼──────────────────────┐
                 ▼                 ▼         ▼                      ▼
        ┌──────────────────┐ ┌──────────┐ ┌──────────────────┐ ┌──────────────────────┐
        │attendance_records│ │  scores  │ │ student_results  │ │national_exam_results │
        │ daily present /  │ │ (checked │►│ average, RANK,   │ │ Grade 9 / Grade 12   │
        │ absent / late    │ │ vs. max) │ │ mention          │ │ (linked to student)  │
        └──────────────────┘ └──────────┘ └────────┬─────────┘ └──────────────────────┘
                                                   ▼
                                    ┌───────────────────────────────┐
                                    │ notifications → Telegram to   │
                                    │ parents · announcements       │
                                    │ audit_logs (who changed what) │
                                    └───────────────────────────────┘

  Legend:  A ──< B   one A has many B        A >── B   many-to-one
```

### 3.2 Detailed Entity Relationship Diagram

This diagram shows on GitHub automatically. In VS Code, install the extension **"Markdown Preview Mermaid Support"** and open the Markdown preview (`Ctrl+Shift+V`).

```mermaid
erDiagram
    PROVINCES ||--o{ DISTRICTS : has
    DISTRICTS ||--o{ COMMUNES : has
    DISTRICTS ||--o{ SCHOOLS : contains
    SCHOOLS ||--o{ SCHOOL_LEVELS : teaches
    EDUCATION_LEVELS ||--o{ SCHOOL_LEVELS : ""
    EDUCATION_LEVELS ||--o{ GRADES : has

    USERS ||--o{ USER_ROLES : has
    ROLES ||--o{ USER_ROLES : ""
    ROLES ||--o{ ROLE_PERMISSIONS : ""
    PERMISSIONS ||--o{ ROLE_PERMISSIONS : ""
    USERS ||--o{ USER_SESSIONS : "logged in on"
    USERS ||--o{ VERIFICATION_CODES : ""
    USERS |o--o{ LOGIN_HISTORY : ""
    USERS |o--o| STAFF : "login of"
    USERS |o--o| GUARDIANS : "login of"

    STAFF ||--o{ SCHOOL_STAFF : "works at"
    SCHOOLS ||--o{ SCHOOL_STAFF : employs
    STUDENTS ||--o{ STUDENT_GUARDIANS : ""
    GUARDIANS ||--o{ STUDENT_GUARDIANS : ""

    ACADEMIC_YEARS ||--o{ SEMESTERS : has
    SEMESTERS ||--o{ ASSESSMENT_PERIODS : has
    ACADEMIC_YEARS ||--o{ CURRICULUM_SUBJECTS : ""
    GRADES ||--o{ CURRICULUM_SUBJECTS : ""
    TRACKS |o--o{ CURRICULUM_SUBJECTS : ""
    SUBJECTS ||--o{ CURRICULUM_SUBJECTS : ""
    EDUCATION_LEVELS ||--o{ MENTION_RULES : ""

    SCHOOLS ||--o{ CLASSES : has
    ACADEMIC_YEARS ||--o{ CLASSES : ""
    GRADES ||--o{ CLASSES : ""
    TRACKS |o--o{ CLASSES : ""
    STAFF |o--o{ CLASSES : "homeroom"

    STUDENTS ||--o{ ENROLLMENTS : ""
    CLASSES ||--o{ ENROLLMENTS : ""
    CLASSES ||--o{ TEACHING_ASSIGNMENTS : ""
    SUBJECTS ||--o{ TEACHING_ASSIGNMENTS : ""
    STAFF ||--o{ TEACHING_ASSIGNMENTS : teaches

    CLASSES ||--o{ ATTENDANCE_SESSIONS : ""
    ATTENDANCE_SESSIONS ||--o{ ATTENDANCE_RECORDS : ""
    ENROLLMENTS ||--o{ ATTENDANCE_RECORDS : ""
    ENROLLMENTS ||--o{ SCORES : ""
    ASSESSMENT_PERIODS ||--o{ SCORES : ""
    SUBJECTS ||--o{ SCORES : ""
    ENROLLMENTS ||--o{ STUDENT_RESULTS : ""
    MENTION_RULES |o--o{ STUDENT_RESULTS : ""
    STUDENTS ||--o{ NATIONAL_EXAM_RESULTS : ""
    STUDENTS ||--o{ STUDENT_TRANSFERS : ""
    SCHOOLS |o--o{ STUDENT_TRANSFERS : "from / to"
    STUDENTS ||--o{ STUDENT_CERTIFICATES : ""
    NATIONAL_EXAM_RESULTS |o--o| STUDENT_CERTIFICATES : ""
    STUDENTS ||--o{ PRIOR_EDUCATION_RECORDS : ""
    USERS ||--o{ NOTIFICATIONS : receives

    SCHOOLS {
        bigint id PK
        varchar emis_code UK
        varchar name_kh
        int district_id FK
        int commune_id FK
    }
    USERS {
        bigint id PK
        varchar username UK
        varchar password_hash
        bigint telegram_chat_id
        char preferred_language
        boolean must_change_password
        int failed_login_count
        timestamp locked_until
    }
    USER_SESSIONS {
        bigint id PK
        bigint user_id FK
        varchar refresh_token_hash UK
        timestamp expires_at
        timestamp revoked_at
    }
    VERIFICATION_CODES {
        bigint id PK
        bigint user_id FK
        varchar purpose
        varchar code_hash
        timestamp expires_at
        timestamp used_at
    }
    LOGIN_HISTORY {
        bigint id PK
        bigint user_id FK
        boolean success
        varchar failure_reason
        timestamp created_at
    }
    PERMISSIONS {
        int id PK
        varchar code UK
    }
    ROLE_PERMISSIONS {
        smallint role_id PK
        int permission_id PK
    }
    USER_ROLES {
        bigint user_id FK
        smallint role_id FK
        bigint school_id FK
        int district_id FK
        smallint province_id FK
    }
    STAFF {
        bigint id PK
        bigint user_id FK
        varchar staff_code UK
        varchar name_kh
        char gender
    }
    STUDENTS {
        bigint id PK
        varchar student_code UK
        varchar name_kh
        char gender
        date date_of_birth
        boolean is_id_poor
        boolean has_disability
    }
    GUARDIANS {
        bigint id PK
        bigint user_id FK
        varchar name_kh
        varchar phone
    }
    STUDENT_GUARDIANS {
        bigint student_id PK
        bigint guardian_id PK
        varchar relationship
        boolean is_primary
    }
    ACADEMIC_YEARS {
        int id PK
        varchar name
        date start_date
        date end_date
        boolean is_current
    }
    ASSESSMENT_PERIODS {
        int id PK
        int semester_id FK
        varchar period_type
        smallint month
        boolean is_locked
    }
    CURRICULUM_SUBJECTS {
        int id PK
        int academic_year_id FK
        smallint grade_id FK
        smallint track_id FK
        int subject_id FK
        numeric max_score
        numeric coefficient
    }
    MENTION_RULES {
        int id PK
        smallint level_id FK
        numeric min_percent
        numeric max_percent
        varchar mention_kh
        varchar letter_grade
    }
    CLASSES {
        bigint id PK
        bigint school_id FK
        int academic_year_id FK
        smallint grade_id FK
        smallint track_id FK
        varchar name
        varchar shift
        bigint homeroom_staff_id FK
    }
    ENROLLMENTS {
        bigint id PK
        bigint student_id FK
        bigint class_id FK
        varchar status
        boolean is_repeater
        varchar year_result
    }
    TEACHING_ASSIGNMENTS {
        bigint id PK
        bigint class_id FK
        int subject_id FK
        bigint staff_id FK
    }
    ATTENDANCE_SESSIONS {
        bigint id PK
        bigint class_id FK
        bigint school_id FK
        date attendance_date
        varchar session
        bigint taken_by FK
    }
    ATTENDANCE_RECORDS {
        bigint id PK
        bigint attendance_session_id FK
        bigint enrollment_id FK
        bigint school_id FK
        date attendance_date
        varchar status
    }
    SCORES {
        bigint id PK
        int academic_year_id FK
        bigint school_id FK
        bigint enrollment_id FK
        int assessment_period_id FK
        int subject_id FK
        numeric score
        boolean is_absent
    }
    STUDENT_RESULTS {
        bigint id PK
        bigint enrollment_id FK
        varchar result_type
        numeric average
        int class_rank
        int mention_rule_id FK
        timestamp published_at
    }
    NATIONAL_EXAM_RESULTS {
        bigint id PK
        bigint student_id FK
        varchar exam_type
        char overall_grade
        boolean passed
    }
    NOTIFICATIONS {
        bigint id PK
        bigint user_id FK
        varchar channel
        varchar status
    }
    STUDENT_TRANSFERS {
        bigint id PK
        bigint student_id FK
        bigint from_school_id FK
        bigint to_school_id FK
        varchar transfer_type
        varchar status
    }
    STUDENT_CERTIFICATES {
        bigint id PK
        bigint student_id FK
        varchar certificate_type
        varchar certificate_number
        date issued_on
    }
    PRIOR_EDUCATION_RECORDS {
        bigint id PK
        bigint student_id FK
        varchar academic_year_name
        smallint grade_id FK
        varchar result
    }
```

### 3.3 The Core Idea in One Line

```
School → Class (grade + year) → Enrollment (student in class) → Attendance / Scores → Results (rank) → Report book / Telegram
```

---

## 4. Tables

**Common conventions**
- `id`: auto-increment primary key (PK)
- `FK`: foreign key, a link to another table
- `created_at` / `updated_at`: timestamps on most tables (not repeated below)
- Gender is stored as `M` / `F` (ប្រុស / ស្រី)

### 4.1 Locations

**`provinces`**: the 25 provinces and the capital

| Column | Type | Notes |
|---|---|---|
| id | smallint | PK |
| code | varchar(2) | National gazetteer code, e.g. `12` = Phnom Penh |
| name_kh | varchar | ភ្នំពេញ |
| name_en | varchar | Phnom Penh |

**`districts`**: district / khan / city

| Column | Type | Notes |
|---|---|---|
| id | int | PK |
| province_id | FK → provinces | |
| code | varchar(4) | Unique |
| name_kh, name_en | varchar | |

**`communes`**: commune / sangkat

| Column | Type | Notes |
|---|---|---|
| id | int | PK |
| district_id | FK → districts | |
| code | varchar(6) | Unique |
| name_kh, name_en | varchar | |

> Districts and communes can be imported from the national gazetteer.

### 4.2 Education Structure

**`education_levels`**: fixed data

| id | code | name_kh | grades |
|---|---|---|---|
| 1 | PRIMARY | បឋមសិក្សា | 1–6 |
| 2 | LOWER_SECONDARY | មធ្យមសិក្សាបឋមភូមិ | 7–9 |
| 3 | UPPER_SECONDARY | មធ្យមសិក្សាទុតិយភូមិ | 10–12 |

**`grades`**: grades 1 to 12 (`id` = grade number)

| Column | Type | Notes |
|---|---|---|
| id | smallint | 1–12 |
| level_id | FK → education_levels | |
| name_kh | varchar | ថ្នាក់ទី៧ |
| name_en | varchar | Grade 7 |

**`tracks`**: upper-secondary streams ⚠️

| id | code | name_kh |
|---|---|---|
| 1 | SCIENCE | ថ្នាក់វិទ្យាសាស្ត្រ |
| 2 | SOCIAL_SCIENCE | ថ្នាក់វិទ្យាសាស្ត្រសង្គម |

### 4.3 Schools

**`schools`**

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| emis_code | varchar | MoEYS EMIS code (optional, unique) |
| name_kh | varchar | Required |
| name_en | varchar | |
| district_id | FK → districts | Required |
| commune_id | FK → communes | |
| village, phone, email | varchar | |
| is_active | boolean | |

**`school_levels`**: which levels a school teaches. A combined high school (grades 7–12) has 2 rows.

| Column | Type | Notes |
|---|---|---|
| school_id | FK → schools | PK part |
| level_id | FK → education_levels | PK part |

### 4.4 Users and Permissions

**`users`**: everyone who logs in

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| username | varchar | Unique |
| password_hash | varchar | Never store plain passwords |
| display_name | varchar | |
| phone, email | varchar | |
| telegram_chat_id | bigint | For Telegram bot notifications |
| preferred_language | char(2) | `km` (default) or `en` |
| is_active | boolean | Disabled accounts cannot log in |
| must_change_password | boolean | `true` for new accounts → forced to change at first login |
| password_changed_at | timestamp | |
| failed_login_count | int | Wrong passwords in a row; reset after a successful login |
| locked_until | timestamp | Account locked (e.g. 15 min after 5 wrong passwords) |
| last_login_at | timestamp | |

**`roles`**: fixed data

| Code | Khmer | Typical scope |
|---|---|---|
| SUPER_ADMIN | អ្នកគ្រប់គ្រងប្រព័ន្ធ | Whole system |
| MINISTRY_OFFICER | មន្ត្រីក្រសួង | Whole country |
| PROVINCE_OFFICER | មន្ត្រីមន្ទីរអប់រំ | One province |
| DISTRICT_OFFICER | មន្ត្រីការិយាល័យអប់រំ | One district |
| SCHOOL_DIRECTOR | នាយកសាលា | One school |
| SCHOOL_ADMIN | បុគ្គលិករដ្ឋបាលសាលា | One school |
| TEACHER | គ្រូបង្រៀន | One school |
| PARENT | មាតាបិតា/អាណាព្យាបាល | Own children only |
| STUDENT | សិស្ស | Own data only |

**`user_roles`**: gives a user a role *for a scope*

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| user_id | FK → users | |
| role_id | FK → roles | |
| school_id | FK → schools | Set for school roles |
| district_id | FK → districts | Set for district officers |
| province_id | FK → provinces | Set for provincial officers |

**Rule:** at most one of `school_id` / `district_id` / `province_id` is set. All empty means nationwide.

#### Login and Security Tables

**`user_sessions`**: keeps a user logged in on each device (refresh tokens)

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| user_id | FK → users | |
| refresh_token_hash | varchar | **Hash** of the token, never the token itself |
| device_name | varchar | e.g. "Android – Chrome" |
| ip_address | varchar | |
| created_at | timestamp | |
| last_used_at | timestamp | |
| expires_at | timestamp | e.g. 30 days |
| revoked_at | timestamp | Set when the user logs out or an admin forces logout |

**`verification_codes`**: one-time codes (OTP) for password reset, phone check and Telegram linking

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| user_id | FK → users | |
| purpose | varchar | `PASSWORD_RESET`, `PHONE_VERIFY`, `TELEGRAM_LINK` |
| code_hash | varchar | Hash of the 6-digit code |
| sent_to | varchar | Telegram chat (no SMS) |
| attempts | smallint | Max 5 tries |
| expires_at | timestamp | e.g. 10 minutes |
| used_at | timestamp | A code can be used only once |
| created_at | timestamp | |

**`login_history`**: every login attempt, successful or not (security and audit)

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| user_id | FK → users | Empty if the username does not exist |
| username_tried | varchar | |
| success | boolean | |
| failure_reason | varchar | `WRONG_PASSWORD`, `LOCKED`, `DISABLED`, `UNKNOWN_USER` |
| ip_address | varchar | |
| user_agent | varchar | Browser / device |
| created_at | timestamp | Partition by month; keep 1 year |

**`permissions`** and **`role_permissions`**: what each role is allowed to do

| Table | Columns | Example |
|---|---|---|
| `permissions` | id, code, name_kh, name_en | `SCORE_ENTER`, `SCORE_APPROVE`, `STUDENT_EDIT`, `REPORT_VIEW_DISTRICT` |
| `role_permissions` | role_id, permission_id (PK both) | TEACHER → `SCORE_ENTER`; SCHOOL_DIRECTOR → `SCORE_APPROVE` |

> With this, permissions can be changed by editing data instead of the code.

#### How Login Works for Each User Type

| User | How they log in | Tables used |
|---|---|---|
| **Teacher / Director / Staff** | Username (or phone) + password | `users` → `user_roles` → `role_permissions`; `user_sessions` keeps them logged in |
| **District / Province officer** | Username + password | Same; `user_roles.district_id` / `province_id` limits what they see |
| **Parent** | **Telegram bot** (main) or phone + password | Parent opens the bot → gets a 6-digit code from the school (printed or shown by the school admin) → `verification_codes` (`TELEGRAM_LINK`) → `users.telegram_chat_id` saved |
| **Student** (optional, upper secondary) | Student code + password | `students.user_id` → `users` |

#### Login Flow

```
1. User enters username + password
2. Find user in `users` (by username)
     ├─ not found           → log in `login_history` (UNKNOWN_USER) → "wrong username or password"
     ├─ is_active = false   → DISABLED
     └─ locked_until > now  → LOCKED
3. Check password against `password_hash` (BCrypt / Argon2)
     ├─ wrong → failed_login_count + 1 → if ≥ 5: locked_until = now + 15 min
     └─ right → failed_login_count = 0, last_login_at = now
4. must_change_password? → force password change screen
5. Load roles + scope (`user_roles`) and permissions (`role_permissions`)
6. Create access token (short, ~15 min) + refresh token (saved as hash in `user_sessions`)
7. Write `login_history` (success)
```

#### Security Rules

- **Passwords:** stored only as a hash (BCrypt or Argon2), never plain text, never emailed or sent on Telegram
- **Tokens and codes:** stored as hashes, so a database leak does not expose them
- **Lockout:** 5 wrong passwords → locked for 15 minutes
- **Generic error message:** always "wrong username or password" (don't reveal which one is wrong)
- **New accounts:** created by the school with a temporary password + `must_change_password = true`
- **Logout everywhere:** set `revoked_at` on all of a user's `user_sessions` (e.g. lost phone)
- **Optional later:** two-step verification (OTP) for directors and officers, who can see many schools

### 4.5 People

**`staff`**: teachers, directors and other staff

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| user_id | FK → users | Optional (login account) |
| staff_code | varchar | Civil servant ID, unique |
| name_kh | varchar | Required |
| name_latin | varchar | |
| gender | char(1) | M / F |
| date_of_birth | date | |
| phone, qualification | varchar | |

**`school_staff`**: where a staff member works and in what position. History is kept, so transfers are recorded.

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| school_id | FK → schools | |
| staff_id | FK → staff | |
| position | varchar | DIRECTOR, DEPUTY_DIRECTOR, TEACHER, ADMIN_STAFF, LIBRARIAN, OTHER |
| start_date | date | |
| end_date | date | Empty = still working there |

**`students`**: one record per student, for life

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| student_code | varchar | **Official student ID** (PM decision 2026-12-03); unique; format checked by a configurable pattern. Students without an official ID yet get a temporary code (`TMP-…`) that is replaced later (BR-009) |
| name_kh | varchar | Required |
| name_latin | varchar | |
| gender | char(1) | M / F |
| date_of_birth | date | Required |
| place_of_birth | varchar | |
| ethnicity | varchar | Useful for indigenous-minority reports |
| commune_id | FK → communes | Home address |
| village, address_detail | varchar | |
| has_disability | boolean | |
| disability_note | varchar | |
| is_id_poor | boolean | ID Poor household |
| id_poor_level | smallint | 1 or 2 |
| id_poor_number | varchar | |
| photo_url | varchar | |
| user_id | FK → users | Optional (student login) |

**`guardians`**: parents / guardians

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| name_kh | varchar | Required |
| name_latin | varchar | |
| gender | char(1) | |
| phone | varchar | |
| occupation | varchar | |
| user_id | FK → users | Login + Telegram |

**`student_guardians`**: links students and guardians (many-to-many: one parent can have several children)

| Column | Type | Notes |
|---|---|---|
| student_id | FK → students | PK part |
| guardian_id | FK → guardians | PK part |
| relationship | varchar | FATHER, MOTHER, GRANDPARENT, SIBLING, GUARDIAN, OTHER |
| is_primary | boolean | Main contact. Only one per student. |

### 4.6 Academic Calendar

**`academic_years`**

| Column | Type | Notes |
|---|---|---|
| id | int | PK |
| name | varchar | e.g. `2025-2026` |
| start_date, end_date | date | ⚠️ Start month is configurable |
| is_current | boolean | Only one year can be current |

**`semesters`**

| Column | Type | Notes |
|---|---|---|
| id | int | PK |
| academic_year_id | FK → academic_years | |
| number | smallint | 1 or 2 |
| start_date, end_date | date | |

**`assessment_periods`**: each time scores are entered

| Column | Type | Notes |
|---|---|---|
| id | int | PK |
| academic_year_id | FK | |
| semester_id | FK → semesters | |
| period_type | varchar | `MONTHLY_TEST` or `SEMESTER_EXAM` |
| month | smallint | Required for monthly tests (e.g. 12 = December) |
| name_kh | varchar | e.g. ប្រឡងប្រចាំខែធ្នូ |
| sort_order | smallint | Display order |
| is_locked | boolean | When locked, scores can no longer be changed |

### 4.7 Curriculum Settings (where the levels differ)

**`subjects`**: master list of subjects

| Column | Type | Notes |
|---|---|---|
| id | int | PK |
| code | varchar | e.g. `MATH`, `KHMER`, `PHYSICS` |
| name_kh | varchar | គណិតវិទ្យា |
| name_en | varchar | Mathematics |
| is_active | boolean | |

**`curriculum_subjects`**: **the key table.** It defines which subjects each grade studies, with the max score and weight, for each year.

| Column | Type | Notes |
|---|---|---|
| id | int | PK |
| academic_year_id | FK | Rules can change each year |
| grade_id | FK → grades | |
| track_id | FK → tracks | Empty = no track |
| subject_id | FK → subjects | |
| max_score | numeric | ⚠️ e.g. 10 for primary, 50/75/100 for secondary |
| coefficient | numeric | ⚠️ Weight in the average (default 1) |
| hours_per_week | numeric | |
| is_counted_in_average | boolean | Some subjects may not count |
| sort_order | smallint | Order on the report card |

*Example (values are illustrative only ⚠️):*

| Year | Grade | Track | Subject | Max | Coef |
|---|---|---|---|---|---|
| 2025-26 | 4 | – | Khmer | 10 | 1 |
| 2025-26 | 8 | – | Mathematics | 50 | 2 |
| 2025-26 | 12 | Science | Physics | 75 | 1 |
| 2025-26 | 12 | Social Science | History | 75 | 1 |

**`mention_rules`**: mention and letter-grade bands, per level, as a 0–100 percentage ⚠️

| Column | Type | Notes |
|---|---|---|
| id | int | PK |
| academic_year_id | FK | |
| level_id | FK → education_levels | |
| min_percent, max_percent | numeric | e.g. 90–100 |
| mention_kh | varchar | ល្អប្រសើរ, ល្អណាស់, ល្អ, ល្អបង្គួរ, មធ្យម, ខ្សោយ |
| letter_grade | varchar | A, B, C, D, E, F |
| is_passing | boolean | |

### 4.8 Classes

**`classes`**: a class section in one school, one year

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| school_id | FK → schools | |
| academic_year_id | FK | |
| grade_id | FK → grades | |
| track_id | FK → tracks | Upper secondary only |
| name | varchar | e.g. `7A`, `12 វិទ្យាសាស្ត្រ 1` (unique per school per year) |
| shift | varchar | MORNING, AFTERNOON, FULL_DAY |
| homeroom_staff_id | FK → staff | គ្រូបន្ទុកថ្នាក់ |
| room | varchar | |

**`enrollments`**: a student in a class for a year

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| student_id | FK → students | |
| class_id | FK → classes | |
| enrolled_on | date | |
| status | varchar | ACTIVE, TRANSFERRED_OUT, DROPPED_OUT, COMPLETED |
| left_on | date | When transferred or dropped out |
| leave_reason | varchar | Important for dropout analysis |
| is_repeater | boolean | Repeating this grade |
| year_result | varchar | PROMOTED, REPEAT, GRADUATED |

**Rules:**
- A student can be **ACTIVE in only one class** at a time.
- A mid-year transfer creates **two** enrollments: the old one becomes `TRANSFERRED_OUT` and a new one is `ACTIVE`.

**`teaching_assignments`**: who teaches which subject in which class

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| class_id | FK → classes | |
| subject_id | FK → subjects | |
| staff_id | FK → staff | |

- **Primary:** the homeroom teacher has a row for every subject.
- **Secondary:** a different teacher for each subject.
- One teacher per subject per class.

### 4.9 Attendance

Attendance uses **two tables** so we do not store one row for every present student every day (that would be ~600 million rows per year at 10,000 schools).

**`attendance_sessions`**: "attendance was taken for this class on this day"

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| class_id | FK → classes | |
| school_id | FK → schools | Copied from the class, for fast filtering |
| academic_year_id | FK | Used for partitioning |
| attendance_date | date | |
| session | varchar | Always `FULL_DAY`: attendance is taken **once per day** (BR-020, PM decision 2026-12-03). Kept so per-session attendance could be turned on later |
| taken_by | FK → users | |
| taken_at | timestamp | |

**Rule:** one attendance per class per date.

**`attendance_records`**: **only students who were NOT present** (absent or late)

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| attendance_session_id | FK → attendance_sessions | |
| enrollment_id | FK → enrollments | |
| school_id | FK → schools | For fast filtering |
| academic_year_id | FK | Used for partitioning |
| attendance_date | date | Copied from the session, for reports |
| status | varchar | LATE, ABSENT_PERMISSION (ច្បាប់), ABSENT_NO_PERMISSION |
| note | varchar | |

**How to read it:** if a session exists and a student has no record → the student was **present**. If no session exists → attendance was **not taken** that day.

**Rule:** one record per student per session.

### 4.10 Scores and Results

**`scores`**: raw scores entered by teachers (the largest table, ~300 million rows/year)

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| academic_year_id | FK | Used for partitioning |
| school_id | FK → schools | For fast filtering and access control |
| enrollment_id | FK → enrollments | |
| assessment_period_id | FK → assessment_periods | |
| subject_id | FK → subjects | |
| score | numeric | Empty if absent |
| is_absent | boolean | Absent from the test |
| entered_by | FK → users | |

**Validation rules** (enforced by the database):
- One score per student per subject per period
- Score must be between 0 and that subject's `max_score` for the class's grade and track
- The subject must be in the class's curriculum
- The period must be in the same academic year as the class
- No changes once the period `is_locked`

**`student_results`**: calculated averages and **class ranking (ចំណាត់ថ្នាក់)**

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| academic_year_id | FK | Used for partitioning |
| school_id | FK → schools | For fast filtering and access control |
| enrollment_id | FK → enrollments | |
| result_type | varchar | `PERIOD` (one month/exam), `SEMESTER`, `YEAR` |
| assessment_period_id | FK | Set when type = PERIOD |
| semester_id | FK | Set when type = SEMESTER |
| total_score | numeric | |
| average | numeric | |
| average_percent | numeric | 0–100, used to find the mention |
| class_rank | int | e.g. 3 |
| class_size | int | e.g. 45 → "rank 3 / 45" |
| mention_rule_id | FK → mention_rules | |
| absences_permission | int | |
| absences_no_permission | int | |
| teacher_comment | text | |
| calculated_at | timestamp | |
| published_at | timestamp | Parents can see it only once published |

> This table is **calculated by the application** from `scores` and `curriculum_subjects`. It is stored so report books load fast and ranks stay fixed after publishing.

**`national_exam_results`**: Grade 9 and Grade 12 (Bac II)

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| student_id | FK → students | |
| academic_year_id | FK | |
| exam_type | varchar | GRADE_9, GRADE_12 |
| candidate_number | varchar | |
| track_id | FK → tracks | Grade 12 |
| total_score | numeric | |
| overall_grade | char(1) | A–F |
| passed | boolean | |
| subject_grades | json | e.g. `{"MATH":"B","KHMER":"A"}` |

### 4.11 Scholarships

**`scholarships`**: id, name_kh, name_en, provider

**`student_scholarships`**: id, student_id, scholarship_id, academic_year_id, amount_riel, note

### 4.12 Communication

**`announcements`**

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| school_id | FK | Empty = all schools |
| class_id | FK | Empty = whole school |
| audience | varchar | ALL, STAFF, PARENTS, STUDENTS |
| title, body | text | |
| created_by | FK → users | |
| published_at | timestamp | |

**`notifications`**: outgoing messages (mainly **Telegram**), kept so failed messages can be resent

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| user_id | FK → users | Recipient |
| channel | varchar | TELEGRAM, IN_APP (no SMS) |
| message | text | |
| status | varchar | PENDING, SENT, FAILED |
| error | text | |
| related_type, related_id | | e.g. ATTENDANCE #123 |
| sent_at | timestamp | |

### 4.13 Student History (Grade 1 → Grade 12)

A student's full history, from primary through lower secondary to upper secondary, is kept by combining:

| Table | What it keeps |
|---|---|
| `students` | **One record for life.** Never duplicated when the student changes grade, level or school. |
| `enrollments` | **One row per class per year.** Through `classes` it gives the school, grade, track, year, repeat and dropout status, and the year result. |
| `student_results` | Monthly, semester and yearly averages and ranks for every year |
| `attendance_records` | Absences for every year |
| `national_exam_results` | Grade 9 and Grade 12 exam results |
| `student_transfers` *(new)* | Every move between schools, including level changes (primary → lower secondary → upper secondary) |
| `student_certificates` *(new)* | Certificates and diplomas received |
| `prior_education_records` *(new)* | Years studied **before the system existed** or **outside it** (private school, abroad) |

**Example: one student's history**

| Year | Level | Grade | School | Result | Source |
|---|---|---|---|---|---|
| 2014-15 | Primary | 1 | Primary School A | Promoted | `prior_education_records` (before system) |
| … | … | … | … | … | … |
| 2019-20 | Primary | 6 | Primary School A | Promoted, certificate | `enrollments` + `student_certificates` |
| 2020-21 | Lower Secondary | 7 | Secondary School B | Promoted | `enrollments` (+ `student_transfers` A → B) |
| 2021-22 | Lower Secondary | 8 | Secondary School B | **Repeat** | `enrollments.year_result` |
| 2022-23 | Lower Secondary | 8 | Secondary School B | Promoted | `enrollments.is_repeater = true` |
| 2023-24 | Lower Secondary | 9 | Secondary School B | Grade 9 exam: B | `enrollments` + `national_exam_results` |
| 2024-25 | Upper Secondary | 10 | High School C | Promoted | `enrollments` (+ `student_transfers` B → C) |
| 2025-26 | Upper Secondary | 11 | High School C (Science) | Promoted | `enrollments` (class track = Science) |
| 2026-27 | Upper Secondary | 12 | High School C (Science) | Bac II: A, Graduated | `national_exam_results` |

**`student_transfers`**: a move from one school to another

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| student_id | FK → students | |
| from_school_id | FK → schools | Empty if coming from outside the system |
| to_school_id | FK → schools | Empty if leaving the system (e.g. moving abroad) |
| from_enrollment_id | FK → enrollments | The enrollment that ended |
| to_enrollment_id | FK → enrollments | The new enrollment (filled when the new school accepts) |
| transfer_type | varchar | `LEVEL_CHANGE` (6→7, 9→10), `MID_YEAR`, `BETWEEN_YEARS`, `FROM_OUTSIDE`, `TO_OUTSIDE` |
| reason | varchar | e.g. family moved, finished primary |
| transfer_letter_no | varchar | Number of the official transfer letter (free text; PM confirmed 2026-12-03) |
| requested_at | date | |
| status | varchar | `REQUESTED`, `ACCEPTED`, `REJECTED`, `CANCELLED` |
| approved_by | FK → users | Director of the receiving school |
| approved_at | timestamp | |

**How a transfer works:**
1. School A marks the old enrollment `TRANSFERRED_OUT` (or `COMPLETED` at the end of grade 6/9) and creates a transfer `REQUESTED`.
2. School B finds the **same student record** (by `student_code`), accepts, and creates a new enrollment.
3. School B can now see the student's **full past history**, so no re-typing is needed and no duplicate student is created.

**`student_certificates`**: certificates and diplomas

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| student_id | FK → students | |
| certificate_type | varchar | `PRIMARY_COMPLETION`, `LOWER_SECONDARY_DIPLOMA` (Grade 9), `UPPER_SECONDARY_DIPLOMA` (Bac II), `OTHER` ⚠️ |
| academic_year_id | FK | |
| school_id | FK → schools | Issuing school |
| national_exam_result_id | FK → national_exam_results | For Grade 9 / 12 |
| certificate_number | varchar | Official number |
| issued_on | date | |
| file_url | varchar | Scanned copy |

**`prior_education_records`**: history from before the system or from outside it

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| student_id | FK → students | |
| academic_year_name | varchar | e.g. `2014-2015` |
| grade_id | FK → grades | |
| school_id | FK → schools | If the school is in the system |
| school_name_text | varchar | If not (private school, abroad) |
| result | varchar | PROMOTED, REPEAT, … |
| average | numeric | If known |
| note | varchar | |
| entered_by | FK → users | |

> When the system starts, schools import past years here (from paper or Excel), so history is complete from Grade 1 even for students who were already in Grade 9.

**`v_student_history`** (a view, not a table): combines `prior_education_records` and `enrollments → classes → schools → grades` into **one timeline per student**, ordered by year. Used for:
- Student profile → "History" tab
- Transfer acceptance at the new school
- Dropout analysis (where and when students leave)
- Following students across the whole system: primary → lower secondary → upper secondary completion rates

### 4.14 Audit

**`audit_logs`**: who changed what, and when (especially scores)

| Column | Type | Notes |
|---|---|---|
| id | bigint | PK |
| user_id | FK → users | |
| action | varchar | INSERT, UPDATE, DELETE |
| table_name | varchar | |
| record_id | bigint | |
| old_data, new_data | json | Before / after values |
| created_at | timestamp | |

---

## 5. How Common Tasks Use the Tables

| Task | Tables used |
|---|---|
| Teacher takes attendance | `teaching_assignments` → `classes` → `enrollments` → write 1 `attendance_sessions` row + `attendance_records` for absent/late students only |
| Teacher enters monthly scores | `assessment_periods` + `curriculum_subjects` (max score) → write `scores` |
| Calculate monthly ranking | `scores` × `curriculum_subjects` (coefficients) → write `student_results` (type PERIOD) |
| Print monthly report book | `student_results` + `scores` + `attendance_records` + `mention_rules` |
| Notify parent on Telegram | `student_guardians` → `guardians` → `users.telegram_chat_id` → `notifications` |
| Promote students at year end | `enrollments.year_result` → new `enrollments` in next year's classes |
| District report (enrollment by gender, repeaters, dropouts) | `enrollments` + `students` + `classes`, grouped by school and grade |
| Grade 9 / 12 results | `national_exam_results` |

---

## 6. Reports for District / Provincial Offices

A database **view** (a saved query) will give, per **school, year and grade**:

- Total students / female students
- Repeaters (total / female)
- Dropouts (total / female)
- ID Poor students
- Students with disabilities

Transferred-out students are excluded, so they are not counted twice.

---

## 7. Fixed Starting Data

Loaded when the database is first created:

- 3 education levels, 12 grades, 2 tracks
- 9 roles
- 25 provinces (Khmer and English names)
- A sample subject list ⚠️

Each school or year must set up: academic year, semesters, assessment periods, curriculum subjects, mention rules, classes.

---

## 8. Designed for 10,000 Schools

### 8.1 Expected Data Size

Assumption: 10,000 schools × ~300 students ≈ **3 million students**.

| Table | Rows per year | Rows after 5 years | Approach |
|---|---|---|---|
| `schools`, `classes`, `staff` | < 150,000 | < 1 million | Normal table |
| `students`, `enrollments` | ~3 million | ~15 million | Normal table, good indexes |
| `scores` | ~300 million | ~1.5 billion | **Partition by academic year** |
| `attendance_records` (absences only) | ~30 million | ~150 million | **Partition by academic year** |
| `attendance_sessions` | ~4 million | ~20 million | Partition by academic year |
| `student_results` | ~35 million | ~175 million | **Partition by academic year** |
| `notifications`, `audit_logs` | High | High | Partition by month; delete or archive after 1–2 years |

Rough storage: **~50–80 GB per year** including indexes. PostgreSQL handles this well with the rules below.

### 8.2 Scaling Rules

1. **Partitioning.** `scores`, `attendance_sessions`, `attendance_records` and `student_results` are split into one partition per academic year. Queries for the current year only read the current partition, and old years can be archived or moved to cheaper storage.
2. **`school_id` on big tables.** Copied from the class so that "all scores in my school" does not need extra joins, and so access control can filter quickly.
3. **Store absences only.** Attendance stores exceptions (absent / late), not every present student. This saves ~90% of rows.
4. **Indexes always start with `school_id` or `class_id`**, because almost every screen works inside one school or one class.
5. **Row-level security.** The database itself checks that a user only sees rows for their own school / district / province, as a second safety layer behind the application.
6. **Pre-calculated results.** Ranks and averages are calculated once (when a period closes) and stored in `student_results`, not recalculated on every page view.
7. **Reports from summary tables.** District / provincial / national statistics come from **summary tables refreshed every night**, not from live queries over millions of rows.
8. **Read replica.** A second, read-only copy of the database serves reports and dashboards, so heavy reports never slow down teachers entering data.
9. **Connection pooling** (e.g. PgBouncer) so thousands of teachers can be online at the same time.
10. **Background jobs** for heavy work: ranking calculation, PDF report books, sending Telegram messages.

### 8.3 Peak Load to Plan For

| When | What happens | Plan |
|---|---|---|
| Every morning 7:00–8:00 | Tens of thousands of teachers take attendance | Small, fast writes, connection pooling |
| End of each month | Teachers enter scores; ranks are calculated | Rank calculation runs as background jobs, school by school |
| Report book week | Parents check results on Telegram | Read replica, cached results, notifications sent in a queue |
| Start of school year | Enrollment of millions of students; class creation | Bulk import from Excel, done school by school |

### 8.4 Operations

- **Backups:** daily full backup plus continuous transaction-log backup (restore to any minute)
- **Archiving:** years older than 5 years are moved to archive storage
- **Monitoring:** slow-query and disk-space alerts
- **Hosting:** ⚠️ check MoEYS / government rules on where student data may be stored (in Cambodia or abroad)

### 8.5 Rollout

The design supports 10,000 schools, but the rollout should be gradual:

1. **Pilot:** 1–3 schools (one of each level)
2. **District:** all schools in 1 district
3. **Province:** 1 province
4. **National:** all provinces

Each stage tests training, internet conditions and data quality before the next.

---

## 9. Indexes

### 9.1 What Is an Index?

An index is like the **index at the back of a book**. To find "Battambang" in a 500-page book, you don't read every page: you look it up in the index, which tells you "page 213".

A database index does the same for a table. Without one, to find a student the database must read **every row** (a *full table scan*). With an index, it jumps straight to the right rows.

```
WITHOUT index: find student_code = 'STU-0012345'
  → read 3,000,000 rows one by one ............ ~1–3 seconds

WITH index on student_code:
  → look up the index (a sorted tree) → 1 row ... ~1 millisecond
```

### 9.2 Why We Create Indexes

| Reason | Example in this system |
|---|---|
| **1. Fast searching** | Find a student by code or name among 3 million students |
| **2. Fast joins** | Load all students of class 7A (join `classes` → `enrollments` → `students`) |
| **3. Fast sorting** | Show the class ranking ordered by average |
| **4. Enforce uniqueness** | Two students can never have the same `student_code`; one score per student per subject per test |
| **5. Fast foreign-key checks** | When a class is deleted, the database must check `enrollments` quickly |
| **6. Keep the system usable at scale** | At 10,000 schools, a missing index turns a 5 ms page into a 30-second page |

> **Important:** PostgreSQL automatically indexes **primary keys** and **UNIQUE** columns, but it does **NOT** automatically index **foreign keys**. We must add those ourselves.

### 9.3 The Cost of Indexes (Why Not Index Everything?)

| Cost | Explanation |
|---|---|
| **Slower writes** | Every INSERT/UPDATE must also update each index. 10 indexes on `scores` = 10 extra writes per score. |
| **Disk space** | Indexes can be 30–100% the size of the table. |
| **Memory** | Indexes compete for RAM with table data. |

**Rule:** only create an index when a **real screen or report** needs it. Each index below lists the reason.

### 9.4 Types of Index We Use

| Type | What it is | Used for |
|---|---|---|
| **B-tree** (default) | A sorted tree, good for `=`, `<`, `>`, `BETWEEN`, `ORDER BY` | Almost everything |
| **Unique** | B-tree that also rejects duplicates | Codes, "one score per student per test" |
| **Composite** | Index on several columns, e.g. `(school_id, attendance_date)` | Queries that filter on several columns |
| **Partial** | Index only some rows, e.g. `WHERE status = 'ACTIVE'` | Small, fast index for the rows that matter |
| **GIN trigram** (`pg_trgm`) | Finds text that *contains* a word | Search student / staff by part of a name ⚠️ test with Khmer text |
| **BRIN** | Very small index for data stored in time order | Huge log tables (`audit_logs`) |

**Composite index column order matters.** An index on `(school_id, attendance_date)` helps:
- ✅ `WHERE school_id = 5`
- ✅ `WHERE school_id = 5 AND attendance_date = '2026-12-03'`
- ❌ `WHERE attendance_date = '2026-12-03'` (first column missing, so the index is not used)

It is like a phone book sorted by family name, then first name: you can find all "Sok", or "Sok Dara", but not everyone named "Dara".

### 9.5 Index List

**U** = unique, **P** = partial, **C** = composite.
Primary keys are not listed because they are indexed automatically.

#### Locations, schools, users

| Table | Index on | Type | Why (which screen / query) |
|---|---|---|---|
| `districts` | `province_id` | FK | List districts of a province |
| `communes` | `district_id` | FK | List communes of a district |
| `schools` | `emis_code` | U | Find a school by its MoEYS code; no duplicates |
| `schools` | `district_id` | FK | District officer: list my schools |
| `schools` | `name_kh` | GIN trigram | Search a school by part of its name |
| `school_levels` | `level_id` | FK | "All lower secondary schools" |
| `users` | `username` | U | Login |
| `users` | `telegram_chat_id` | U | Telegram bot: find who is messaging |
| `users` | `phone` | B-tree | Find an account by phone (password reset) |
| `user_roles` | `user_id` | FK | Load a user's permissions at login |
| `user_roles` | `(school_id, role_id)` | C | "Who are the teachers in this school?" |
| `role_permissions` | `permission_id` | FK | "Which roles can approve scores?" |
| `user_sessions` | `refresh_token_hash` | U | **Every app refresh**: find the session by token |
| `user_sessions` | `(user_id)` `WHERE revoked_at IS NULL` | P | "My devices" screen; logout everywhere |
| `verification_codes` | `(user_id, purpose)` `WHERE used_at IS NULL` | P | Check the latest unused code |
| `login_history` | `(user_id, created_at DESC)` | C | "Recent logins" of a user |
| `login_history` | `created_at` | BRIN | Security review by date on a huge table |

#### People

| Table | Index on | Type | Why |
|---|---|---|---|
| `staff` | `staff_code` | U | Find a teacher by civil-servant ID |
| `staff` | `user_id` | U | Find the staff record of the logged-in user |
| `staff` | `name_kh`, `name_latin` | GIN trigram | Search a teacher by name |
| `school_staff` | `(school_id)` `WHERE end_date IS NULL` | P | Current staff of a school |
| `school_staff` | `staff_id` | FK | Work history of a teacher |
| `students` | `student_code` | U | Find a student by code |
| `students` | `user_id` | U | Student login → own record |
| `students` | `name_kh`, `name_latin` | GIN trigram | Search a student by name |
| `guardians` | `user_id` | U | Parent login → own record |
| `guardians` | `phone` | B-tree | Find a parent by phone (registration, Telegram link) |
| `student_guardians` | `guardian_id` | FK | **Parent app: "my children"** (the PK starts with `student_id`, so it can't help here) |
| `student_guardians` | `(student_id)` `WHERE is_primary` | U + P | Only one main contact per student |

#### Calendar and curriculum

| Table | Index on | Type | Why |
|---|---|---|---|
| `academic_years` | `(is_current)` `WHERE is_current` | U + P | Only one current year; find it instantly |
| `semesters` | `(academic_year_id, number)` | U | One semester 1 and one semester 2 per year |
| `assessment_periods` | `(semester_id, period_type, month)` | U | No duplicate "December test" |
| `curriculum_subjects` | `(academic_year_id, grade_id, track_id, subject_id)` | U, C | Score entry: get max score and coefficient; no duplicate rules |
| `mention_rules` | `(academic_year_id, level_id, min_percent)` | C | Find the mention for an average |

#### Classes and enrollments (used on almost every screen)

| Table | Index on | Type | Why |
|---|---|---|---|
| `classes` | `(school_id, academic_year_id, name)` | U, C | **List classes of my school this year**; no two "7A" in one school-year |
| `classes` | `(academic_year_id, grade_id)` | C | National/provincial counts per grade |
| `classes` | `homeroom_staff_id` | FK | Teacher: "my homeroom class" |
| `enrollments` | `(class_id, status)` | C | **Class list: active students of 7A** |
| `enrollments` | `(student_id, class_id)` | U | A student can't be enrolled twice in one class; student history |
| `enrollments` | `(student_id)` `WHERE status = 'ACTIVE'` | U + P | A student is active in only one class; find a student's current class |
| `teaching_assignments` | `(class_id, subject_id)` | U, C | One teacher per subject per class |
| `teaching_assignments` | `staff_id` | FK | **Teacher home screen: "my classes and subjects"** |

#### Attendance (large tables, partitioned by year)

| Table | Index on | Type | Why |
|---|---|---|---|
| `attendance_sessions` | `(academic_year_id, class_id, attendance_date, session)` | U, C | Attendance taken only once per class per day; "was attendance taken today?" |
| `attendance_sessions` | `(school_id, attendance_date)` | C | Director: "which classes have not taken attendance today?" |
| `attendance_records` | `(academic_year_id, attendance_session_id, enrollment_id)` | U, C | One record per student per session |
| `attendance_records` | `(enrollment_id, attendance_date)` | C | **Student's absences this month** (report book, parent app) |
| `attendance_records` | `(school_id, attendance_date)` | C | Daily absence report for a school |

#### Scores and results (largest tables, partitioned by year)

| Table | Index on | Type | Why |
|---|---|---|---|
| `scores` | `(academic_year_id, enrollment_id, assessment_period_id, subject_id)` | U, C | One score per student per subject per test; **report book of one student** |
| `scores` | `(assessment_period_id, subject_id)` | C | Teacher: enter or edit scores for a subject in a test |
| `scores` | `(school_id, assessment_period_id)` | C | Rank calculation for a whole school |
| `student_results` | `(academic_year_id, enrollment_id, result_type, assessment_period_id, semester_id)` | U, C | One result per student per period |
| `student_results` | `(school_id, result_type, assessment_period_id)` | C | **Class ranking list**, school result summary |
| `national_exam_results` | `(student_id, academic_year_id, exam_type)` | U, C | One Grade 9 / Grade 12 result per student per year |
| `national_exam_results` | `(academic_year_id, exam_type)` | C | Pass-rate statistics |

#### Student history

| Table | Index on | Type | Why |
|---|---|---|---|
| `enrollments` | `(student_id, class_id)` | U (already above) | **Student history timeline**: all enrollments of one student |
| `student_transfers` | `(student_id, requested_at)` | C | Transfer history of a student |
| `student_transfers` | `(to_school_id)` `WHERE status = 'REQUESTED'` | P | Director: "students waiting to join my school" |
| `student_transfers` | `from_school_id` | FK | Outgoing transfers / dropout analysis |
| `student_certificates` | `(certificate_type, certificate_number)` | U, C | Verify a certificate by its number; no duplicates |
| `student_certificates` | `student_id` | FK | Student's certificates |
| `prior_education_records` | `student_id` | FK | Student history timeline |

#### Communication and audit

| Table | Index on | Type | Why |
|---|---|---|---|
| `announcements` | `(school_id, published_at DESC)` | C | Latest announcements of my school |
| `notifications` | `(created_at)` `WHERE status = 'PENDING'` | P | Telegram sender: find messages waiting to be sent (tiny index; sent messages are ignored) |
| `notifications` | `(user_id, created_at DESC)` | C | "My notifications" screen |
| `audit_logs` | `(table_name, record_id)` | C | "Who changed this score?" |
| `audit_logs` | `(user_id, created_at)` | C | "What did this user change?" |
| `audit_logs` | `created_at` | BRIN | Find logs by date; very small index on a huge table |

### 9.6 Special Rules for Partitioned Tables

`scores`, `attendance_sessions`, `attendance_records` and `student_results` are split by `academic_year_id` (Section 8). PostgreSQL then requires:

1. **Every UNIQUE index and the primary key must include `academic_year_id`.** That is why the unique indexes above start with it, and the primary key is `(id, academic_year_id)`.
2. Indexes are created on the parent table and PostgreSQL **creates them in every partition automatically**.
3. Queries should **always filter by `academic_year_id`** so only one partition is read (partition pruning).

### 9.7 How to Check Indexes Later

| Check | How |
|---|---|
| Is a query using an index? | Run `EXPLAIN ANALYZE <query>`. Look for `Index Scan` (good) vs `Seq Scan` on a big table (bad). |
| Which queries are slow? | Turn on `pg_stat_statements` and review the slowest queries every month |
| Is an index never used? | Check `pg_stat_user_indexes`. If `idx_scan = 0` after months, drop it (it only slows writes). |
| Big index on a live system? | Create it with `CREATE INDEX CONCURRENTLY` so teachers are not blocked |

### 9.8 Summary

- **Index what screens search, join, filter and sort by.** In this system that is mostly `school_id`, `class_id`, `enrollment_id`, codes and dates.
- **Always index foreign keys**; PostgreSQL does not do it automatically.
- **Use UNIQUE indexes for business rules** (no duplicate scores, one active class per student).
- **Use partial indexes** for small "hot" subsets (pending notifications, active enrollments, current staff).
- **Don't over-index** big write-heavy tables like `scores`; every index slows score entry.
- **Measure, don't guess:** use `EXPLAIN ANALYZE` and add or remove indexes based on real usage.

---

## 10. Questions to Confirm with a School / MoEYS ⚠️

1. **Max score and coefficient** for each subject in each grade (get a real score sheet for each level)
2. **Mention bands** (ល្អប្រសើរ, ល្អ…) and their percentage ranges for each level
3. In which grade do the **science / social science tracks** start?
4. **Current academic calendar**: start month, semester dates, which months have monthly tests
5. ~~How are monthly and semester averages combined?~~ **Decided (BR-035): semester = (monthly average + semester exam) ÷ 2; year = (S1 + S2) ÷ 2**, weights stored as settings.
6. ~~How are ties in ranking handled?~~ **Decided (BR-036 / AMB-003): same rank, next rank skipped (1, 2, 2, 4)**; stored as a setting.
7. ~~Is attendance taken per day or per session?~~ **Decided: per day** (BR-020).
8. Which **report forms** do District Offices require, and in what format?
9. ~~Is there an official **student ID format** for `student_code`?~~ **Decided: `student_code` = the official student ID.** Still needed: one real example to set the format pattern.
10. ~~What does the official **transfer letter** look like?~~ **Decided: the letter number is recorded as free text on every transfer** (BR-014).
11. Which **certificates** are issued (primary completion? Grade 9 diploma? Bac II?) and what numbers do they carry?

---

## 11. Next Steps

1. Review this design and answer the questions in Section 10.
2. Collect sample documents: score sheet, monthly report book (សៀវភៅតាមដាន), attendance register, district report form.
3. Update the design based on the answers.
4. Choose the tech stack (Spring Boot or Django).
5. Turn this design into SQL migration files.
