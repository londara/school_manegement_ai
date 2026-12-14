---
marp: true
paginate: true
title: School Management System — Executive Summary
---

<!-- DRAFT, pending G3. Audience: executives and investors. 10 slides, about 10 minutes. Marp Markdown: `marp EXEC-SUMMARY.md -o EXEC-SUMMARY.pptx` makes a deck. -->

# School Management System
## Executive summary — Phase 1 (pilot)

**DRAFT, pending the G3 release gate** · 2026-12-14

Attendance, scores, report books and parent messages for Cambodian public schools, on a phone.

---

## 1. In one line

**All seven build sprints are done. The release review found no open critical or high security issue, but three things stand between us and the pilot: four PM decisions, backups and alerts, and the data-center cluster.**

---

## 2. The problem

- Schools keep attendance, scores and report books **on paper and in separate Excel files**.
- Averages and ranks are worked out by hand, so report books take **days to weeks** and contain errors.
- Parents learn about absences and results late. Districts collect statistics on paper forms.

---

## 3. What is built

| Scenario | Result |
|---|---|
| Morning attendance | A 40-student class in under 1 minute on a phone. Parents of absent students get a Telegram message |
| Scores → ranking → report book | Automatic averages, ranks and mentions. Report books on the web and as PDF, in Khmer |
| Parents follow their child | Telegram link, alerts, published results for their own children only |
| District statistics | Dashboards updated every night, with no paper forms |
| Transfers | One student record across schools, with full history and no duplicates |

---

## 4. Where we are on the plan (26 weeks)

| Weeks | Work | State |
|---|---|---|
| 1–4 | Requirements and design (G1, G2) | ✅ Approved 2026-12-03 |
| 5–18 | 7 build sprints | ✅ All closed |
| 19–21 | Quality, security, load test → **G3** | 🔶 Round 2 done, score 88.2 of 90 |
| 22–23 | Training, data import, launch | ⏳ |
| 24–26 | Pilot support, KPIs | ⏳ |

---

## 5. Quality in numbers

| | |
|---|---|
| Requirements | 126 (116 in scope), 83 % traced to code |
| Design decisions | 11 ADRs |
| Automated tests | Backend 360 · frontend 473 · E2E 36 (desktop + Android) · test data 36 |
| Code coverage | 93 % of lines (backend and frontend) |
| Accessibility | WCAG 2.1 AA checked automatically on 9 screens |
| Security | One high issue (CVSS 8.8) found in round 1 and fixed the same day. **None at 7.0 or above open** |

---

## 6. How quality is checked

- Every change passes 6 CI jobs: build and tests, migrations, deployment chart, web, and end-to-end with load smoke.
- Every push is scanned for secrets, vulnerable libraries and code flaws, and the images are scanned before deploy.
- A **second AI vendor (Codex)** reviewed the code independently, alongside our own review agents.
- Children's data stays **in Cambodia**: a data center in Phnom Penh, with sensitive fields encrypted.

---

## 7. Risks

| Risk | What we do |
|---|---|
| Not proven at full size or national scale | Full-size load runs are ready to run (needs decision P-1) |
| Backups and alerts not built yet | Must exist before the first school goes live |
| Official MoEYS forms not in hand | Report book uses our own layout until they arrive |
| Small team runs its own servers | Operators, runbooks, quarterly restore drills |

---

## 8. Decisions needed

| # | Decision |
|---|---|
| P-1 | Allow the full-size load runs (reset the test users' password) |
| P-2 | National-scale load test: before G3 or before production? |
| P-3 | May a school assign another school's staff member? |
| P-4 | Login limit per network: 20 a minute is too low for shared school connections |
| P-5 | Two features not built (school import, student lookup): build or drop |
| P-6 | Official forms and report book from the ministry: **decided 2026-12-14, not needed now** |

---

## 9. Next 4 weeks

1. PM decisions P-1 to P-4, then round 3 to reach the score of 90 → **G3**.
2. Build backups and alerts, and set up the data-center cluster.
3. Train the pilot schools and import their data (weeks 22–23).
4. Launch with attendance first, with paper in parallel for two weeks (proposed).

---

## Appendix

- Verdict and scores: `reviews/verdict-release-2.md`
- Operations: `deliverables/06-ops/`
- Full index: `deliverables/INDEX.md`
