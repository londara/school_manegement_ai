# Report book layout checklist (S5-T12)

> **Purpose**: compare our report book PDF (`ReportBookHtml`, S5-T06) with an **official** report book, item by item,
> so every difference gets a decision: change ours, keep ours, or "not needed".
> **Inputs**: one official report book (photo or scan, names may be covered) + one of our PDFs for a student with
> the same kind of result (a monthly test, a semester or the year). Our sample: `target/report-book-class45.pdf`
> (made by `ReportBookHtmlTest` with the real renderer) or any PDF from the staff screen.
> **Who**: PM (decides) with qa-engineer (fills "Official" and "Same?"). Record the outcome in SPRINT-5-LOG (S5-T12).

Legend for **Same?**: ✅ same · ⚠ different, decision needed · ➖ not on the official book.

## 1. Page

| # | Item | Ours today | Official | Same? | Decision |
|---|---|---|---|---|---|
| 1.1 | Paper size and orientation | A4 portrait, 14 mm margins | | | |
| 1.2 | One student per page | Yes (a class PDF = one page per student) | | | |
| 1.3 | Two pages for a year (semester 1 + 2 + year) or one | One page per result | | | |
| 1.4 | Fonts | Khmer OS Muol Light (headings), Khmer OS Battambang (text) | | | |
| 1.5 | Digits | Khmer digits everywhere | | | |

## 2. Header

| # | Item | Ours today | Official | Same? | Decision |
|---|---|---|---|---|---|
| 2.1 | National motto | ព្រះរាជាណាចក្រកម្ពុជា / ជាតិ សាសនា ព្រះមហាក្សត្រ (centered) | | | |
| 2.2 | Ministry / provincial office line | — (not shown) | | | |
| 2.3 | School name | School name in Khmer | | | |
| 2.4 | Title | សៀវភៅតាមដានការសិក្សា + ប្រចាំ<test> / ប្រចាំឆមាស / ប្រចាំឆ្នាំសិក្សា <year> | | | |
| 2.5 | Logo or emblem | — | | | |

## 3. Student

| # | Item | Ours today | Official | Same? | Decision |
|---|---|---|---|---|---|
| 3.1 | Name | ឈ្មោះសិស្ស (Khmer name) | | | |
| 3.2 | Latin name | — | | | |
| 3.3 | Sex | ភេទ ប្រុស / ស្រី | | | |
| 3.4 | Date of birth | ថ្ងៃខែឆ្នាំកំណើត (Khmer digits) | | | |
| 3.5 | Place of birth, parents' names, address | — | | | |
| 3.6 | Class, school year, student ID | ថ្នាក់ទី, ឆ្នាំសិក្សា, អត្តលេខ | | | |
| 3.7 | Photo | — | | | |

## 4. Marks table

| # | Item | Ours today | Official | Same? | Decision |
|---|---|---|---|---|---|
| 4.1 | Subject order and names | Curriculum order (sort order), Khmer names | | | |
| 4.2 | Max score column | ពិន្ទុអតិបរមា | | | |
| 4.3 | Coefficient column | មេគុណ ("—" when not counted) | | | |
| 4.4 | Columns for a monthly test | That test only | | | |
| 4.5 | Columns for a semester | Each monthly test + the exam | | | |
| 4.6 | Columns for the year | All tests of the year | | | |
| 4.7 | Absent mark | អវត្តមាន | | | |
| 4.8 | Score not entered | — | | | |
| 4.9 | Per-subject average / rank / teacher's initials | — | | | |

## 5. Results

| # | Item | Ours today | Official | Same? | Decision |
|---|---|---|---|---|---|
| 5.1 | Total | ពិន្ទុសរុប, always 2 decimals (30.00) | | | |
| 5.2 | Average (and %) | មធ្យមភាគ 14.50 (72.50%), always 2 decimals as on the screen (PM 2026-12-10); scores stay as entered (7.5) | | | |
| 5.3 | Rank | ចំណាត់ថ្នាក់ 2 / 40 | | | |
| 5.4 | Mention | និទ្ទេស (name of the band) | | | |
| 5.5 | Absences | អវត្តមាន មានច្បាប់ … ដង · គ្មានច្បាប់ … ដង · យឺត … ដង | | | |
| 5.6 | Pass / repeat line (year) | — (promotion is separate, S5-T08) | | | |

## 6. Comments and signatures

| # | Item | Ours today | Official | Same? | Decision |
|---|---|---|---|---|---|
| 6.1 | Homeroom teacher's comment | មតិគ្រូបន្ទុកថ្នាក់ (up to 1000 characters) | | | |
| 6.2 | Director's comment | — | | | |
| 6.3 | Parent's comment / signature | — | | | |
| 6.4 | Signature blocks | គ្រូបន្ទុកថ្នាក់ (with name), នាយកសាលា | | | |
| 6.5 | Place and date line ("ធ្វើនៅ … ថ្ងៃទី …") | — | | | |
| 6.6 | School stamp area | — | | | |

## 7. Outcome

| Count | Value |
|---|---|
| Items same | |
| Items to change in ours | |
| Items accepted as different | |
| Decided by / date | |
