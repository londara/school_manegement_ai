# Official score sheets (S5-T12)

One folder per official, hand-calculated sheet. `OfficialSheetTest` compares each one with the system's
calculation and writes `target/official-sheets/<folder>.md`. A folder passes when every difference has a decision
from the PM in its `decisions.csv`. With no folder here the test is skipped ("waiting for the PM").

A worked example that is **not** official is in `../official-sheets-example/sample/` (do not copy its values).

## Files in a folder (e.g. `school-a-grade7-december/`)

All files UTF-8 (in Excel: *Save As → CSV UTF-8*). Khmer digits are fine (they are read as 0–9).

| File | Content |
|---|---|
| `case.properties` | `description=` (where the sheet comes from, which test), `decimals=` (2), `absent_as_zero=` (true / false), `ties=` (SKIP = 1, 2, 2, 4 · DENSE = 1, 2, 2, 3) — as the official rules say |
| `subjects.csv` | **EXT-001** for the sheet's grade: `code,name,max,coefficient,counted` — one line per subject, `counted=false` for a subject not counted in the average |
| `mentions.csv` | **EXT-002**: `min_percent,max_percent,mention` — the mention bands in % of the maximum, the mention exactly as written on the sheet |
| `sheet.csv` | `student,<code>,<code>,…,total,average,percent,rank,mention` — one line per student. Scores as on the sheet; `A` or `អ` = absent; **leave a cell empty only if the sheet has no score** (the test then reports the sheet as incomplete). Leave `total`, `percent` … empty if the sheet does not show them — empty columns are not compared |
| `decisions.csv` | *(after the first run)* `student,field,decision` — one line per difference the PM has looked at, e.g. `S07,average,"Official rounds down: the system will follow (change ticket …)"` or `"Error on the paper sheet"` |

## Anonymizing

Replace names with `S01`, `S02` … in the order of the sheet. Keep every score, absence and figure exactly as written —
also obvious mistakes on the paper: finding them is the point. Do not put names, student IDs, dates of birth or the
school's name in any file here (this folder is in the code repository).

## Running

```bash
bash mvnw -o test -Dtest=OfficialSheetTest
# report: target/official-sheets/<folder>.md
```
