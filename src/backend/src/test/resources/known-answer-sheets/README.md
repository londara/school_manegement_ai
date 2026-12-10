# Synthetic known-answer sheets (S7-T13)

**These are NOT official Ministry documents.** They were made for this project because no official score sheet or
report book was available. They test the result calculation against answers worked out separately. They do not
show that the system matches the Ministry's real rules.

| Folder | What it covers |
|--------|----------------|
| `synthetic-primary-grade4-december` | max 10, Khmer and maths ×2, PE not counted; a tie (1, 2, 2, 4), an absence counted as 0, 7.125 → 7.13 (half up), a percent exactly 50.00 on a band edge |
| `synthetic-secondary-grade8-semester1-exam` | max 50, 8 subjects; a four-way tie at 40.00, absences, quarter points, repeating decimals |
| `synthetic-secondary-grade8-settings-dense-absent-left-out` | the other settings: an absent subject left out of the average, dense ties (1, 2, 2, 3) |

- **Generator:** `src/infra/testdata/known-answers.mjs` uses exact fractions and shares no code with
  `ResultCalculator`. To regenerate, run `node src/infra/testdata/known-answers.mjs src/backend/src/test/resources/known-answer-sheets`.
  Never edit the CSV files by hand.
- **Test:** `KnownAnswerSheetTest` requires every value to match. A synthetic sheet may not have a `decisions.csv`.
- **Mention bands are provisional** (0–49.99 ខ្សោយ, 50–64.99 មធ្យម, 65–79.99 ល្អបង្គួរ, 80–89.99 ល្អ, 90–100 ល្អណាស់)
  until EXT-002. Maxima and coefficients look like EXT-001 but are not official.
- **Report book:** `ReportBookLayoutTest` checks the page for student S02 of the primary sheet against a synthetic
  checklist. Total, average and percent always show 2 decimals, as on the screen (5.00 → ៥.០០). Scores, maxima
  and coefficients are shown as entered.

**Before G3**, the real sheet goes in `../official-sheets/` (see its README) and is compared by `OfficialSheetTest`.
