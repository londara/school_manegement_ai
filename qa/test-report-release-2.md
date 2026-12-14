# QA Test Report — Release Rounds 2 and 3

> **Date**: 2026-12-14 · **Branch**: `dev` · **Author**: qa-engineer (Claude)
> **Previous**: [test-report-release-1.md](test-report-release-1.md) (round 1: backend 344, frontend 473, generator 36, E2E 24)
> **Scope**: the round 2 and 3 fixes (N-01..N-04, CX-R2-01, SEC-03, SEC-04, KM-1, P-4, the MN items) and the full regression.

## 1. Regression

| Suite | Result | Change since round 1 |
|---|---|---|
| Backend `mvnw verify` (H2 and PostgreSQL 18) | **364 tests, 0 failures**, 29 skipped locally (need the CI PostgreSQL) | +20 tests |
| Backend coverage (JaCoCo) | **93.0 % lines** (9,255 / 9,953), 77.0 % branches; CI gate 80 % / 70 % | about the same |
| Frontend (Vitest) | **473 tests, 0 failures** in 99 files | Same count. Attendance and score-summary tests were changed |
| Frontend coverage | **93.89 % lines**, 86.29 % branches, 92.41 % statements | about the same |
| Synthetic data generator | 36 / 36 (CI `testdata` job) | unchanged |
| E2E (Playwright, desktop and Android) | **36 passed** in CI | +12, mostly the axe-core accessibility checks (9 screens) |
| CI on `dev` | Run 49225482308 at `2055ec0`: all 6 jobs green after one e2e rerun. Round 3 run 49229200285 in progress | |

## 2. New tests by finding

| Finding | Test |
|---|---|
| N-01 grace refresh after logout | `AuthFlowIntegrationTest.aJustRotatedTokenCannotReviveASessionAfterLogoutOrLogoutEverywhere` |
| N-02 equal rank or other school | `UserAdminIntegrationTest.noTakeoverOfAnEqualRankOrOfSomeoneWhoAlsoWorksAtAnotherSchool` |
| CX-R2-01 super-admin exception | `UserAdminIntegrationTest.aSuperAdminCanStillResetAnotherSuperAdminAndADirectorCannotEvenSeeThem` |
| N3-01 parallel guesses | `AuthFlowIntegrationTest.parallelGuessesFromManyAddressesAreCappedAtTheLockLimit` (fails on the old code) |
| N3-02 rank at another school | `UserAdminIntegrationTest.aDirectorElsewhereIsStillOnlyASchoolAdminHere` (fails on the old code) |
| P-4 login limits | `AuthFlowIntegrationTest.loginIsRateLimitedPerUsernameAndAddress`, `aWholeSchoolBehindOneAddressCanLogIn` |
| N-03 percent cells | `ExcelSheetsTest.aPercentOrCurrencyCellKeepsItsShownTextSoTheRowFailsValidation` |
| N-04 skipped classes shown | `school-scores.test.tsx` (calculation summary) |
| SEC-03 worker without signing key | `JwtKeysTest.aProcessThatIssuesNoTokensStartsWithoutTheSigningKey`; CI helm render check |
| SEC-03 clean Chromium environment | `ChromiumPdfRendererTest` |
| KM-1 rotation | `duringARotationTokensOfThePreviousKeyStayValid` |
| MN-01..MN-09 | See [verdict round 1](../reviews/verdict-release-1.md) §2 and [round 2](../reviews/verdict-release-2.md) §2 |
| E2E accessibility (QA C-2) | `e2e/accessibility.spec.ts`: 9 screens, WCAG 2.1 AA, desktop and Android |

## 3. Load

| Run | Result |
|---|---|
| CI smoke, run 49225482308 (rerun) | Attendance: 150 sheets in 30 s, 0 errors. Scores: 140 sheets, 0 errors. Results day: children p95 6–58 ms, book p95 8.9 ms (cached, limit 50 ms), 0 errors |
| CI smoke, first try of the same run | Every endpoint about 10 times slower, and the book threshold failed. The rerun passed, so it was the runner, not the code (Skill 07 VS-006) |
| **Full-size runs** (`sms_load`, 100 schools; reports-day refresh) | **Pending PM decision P-1**: the PM resets the synthetic users' password, then the runs go on the local PC. Results will be added here |
| National scale (10,000 schools) | **Before production** (PM decision P-2, 2026-12-14). Needs the data-center cluster |

## 4. Open test gaps

- The MN-01 rollback path and the "not released during a retry" path have no test (backlog).
- The CX-4-01 test (backlog).
- Manual keyboard and contrast check, and the dark theme (QA C-2 manual part).
- A test for each requirement ID: 96 of 116 in-scope requirements cite a test ([trace](../deliverables/04-implementation/TRACE.md) §3).

## 5. Verdict

**CONDITIONAL.** The regression is clean, and every round 2 and 3 fix has a test. The full-size load results (P-1) are still missing, and so is CI on the round 3 commit.
