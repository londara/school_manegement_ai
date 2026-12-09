# ADR-009: Report Book PDFs with Correct Khmer — Headless Chromium

> **Status**: ACCEPTED (PM, 2026-12-09)
> **Date**: 2026-12-09
> **Author**: architect + adapter-builder (Claude)
> **Approver**: [PM name], PM
> **Related ADR**: ADR-002 (hosting), ADR-004 #8 (file links), ADR-007 (jobs)

---

## 1. Context

- Report books must be available as PDF, for one student and for a whole class (FR-RES-004, API-RES-08/09), in Khmer with Khmer digits.
- Khmer is a **complex script**: a consonant followed by the sign ្ (coeng) becomes a small sub-consonant under the previous one (ស្រី, ព្រះ, ក្ស្ត្រ); some vowels are drawn on both sides of the consonant (ោ in ពោធិ៍, ៀ in សៀវភៅ). A PDF engine must apply the font's OpenType shaping rules, or the text is wrong. Many PDF libraries do not.
- PDFs are made by worker jobs (ADR-007), never in a request or a transaction (RA-3-02). One student's PDF is made once and kept in storage; a class PDF is a job.
- **Related requirements:** FR-RES-004, FR-PAR-002, NFR-USE (Khmer), NFR-PERF
- **Related risks:** Khmer rendering (new, RISK-0xx to add), CPU at results time

## 2. Spike (S5-T03, this PC)

One report book page with the national header, a score table, Khmer digits, a teacher comment and a line of hard clusters (`ស្ត្រី ក្ស្ត្រ ព្រឹក្ស ឆ្នាំ ញ្ញ ស្ស ង្គ ន្ទ្រ ស៊ី ប៉ុន្តែ ពោធិ៍`), the same HTML and the same fonts (Khmer OS Battambang for text, Khmer OS Muol Light for the title) in both candidates. Sample page and renders: [ADR-009/](ADR-009/).

| | (1) OpenHTMLtoPDF 1.2.4 (Java, PDFBox) | (2) Headless Chromium (chrome-headless-shell) |
|---|---|---|
| Khmer shaping | ✗ **Wrong**: ្ shown as a visible sign, no sub-consonants, ោ / ៀ split into two marks ([sample](ADR-009/sample-openhtmltopdf.png)) | ✓ **Correct** in every line ([sample](ADR-009/sample-chromium.png)) |
| Time, one page (warm, in process) | 69 ms | 27 ms |
| Time as a command, one student | — | 0.73 s (browser start included) |
| Time as a command, **class of 45 in one PDF** | — | **0.89 s**, 596 KB (fonts embedded once) |
| Runs in | the Java worker | a separate process started by the worker (or a small render service) |
| Licence | LGPL (library) | BSD (Chromium); fonts: Khmer OS, LGPL |

The Java library cannot be used: its output is not readable Khmer, and fixing shaping inside a PDF library is not realistic.

## 3. Decision

> **Report book PDFs are rendered by headless Chromium from server-made HTML, started by the worker as a command (`chrome-headless-shell --print-to-pdf`), one process per PDF job (a whole class in one run). Fonts: Khmer OS (Battambang for text, Muol Light for titles), shipped in the worker image.**

### Main choices

1. **HTML from the server.** The worker builds the report book HTML from the report book data (S5-T05) with a fixed template; every value is HTML-escaped. No user HTML, no scripts, no links to anything outside: fonts are local files.
2. **One process per job.** A class PDF is one HTML with a page break per student: one Chromium start (~0.4 s) for the whole class. The process runs with a time limit (60 s) and is killed after it; the job then retries (ADR-007).
3. **Isolation.** Chromium runs as the worker's non-root user, with network access disabled for the page (`--no-proxy-server`, no external URLs in the HTML; the container has no route out except the database / Redis / storage), a temporary profile directory deleted afterwards, and at most 2 renders at once per worker pod (a semaphore, like password hashing).
4. **Image.** The worker image adds `chrome-headless-shell` (pinned version, updated with the other dependencies by Dependabot / the image scan) and the Khmer OS fonts (`fonts-khmeros`). The API image does not get them.
5. **Developer PC and CI.** The path of the Chromium binary is a setting (`app.pdf.chromium-path`); on this PC and in CI the Playwright copy is used. If no binary is configured, PDF jobs fail with `PDF_UNAVAILABLE` (the screen version of the report book still works).
6. **Storage.** One student's PDF is stored once (`report_book_files`, `files.purpose = REPORT_BOOK`) and deleted on republish (S5-T04); downloads use the 15-minute links of ADR-004 #8.

## 4. Alternatives Considered

| Option | Why not |
|---|---|
| OpenHTMLtoPDF / Flying Saucer / iText without a shaping add-on | Khmer shaping wrong (spike). iText's shaping add-on (pdfCalligraph) is commercial |
| Apache FOP | Complex-script support covers Arabic and some Indic scripts; Khmer not supported reliably; XSL-FO templates are hard to maintain |
| Browser "Print → Save as PDF" only | No server PDF for a whole class or for storage; depends on the user's phone |
| Gotenberg (Chromium behind an HTTP API, MIT) | Same engine; a good later step if PDF volume grows (a separate service scales on its own). Needs Docker, which this PC does not have; the command approach keeps dev and CI simple. Can replace the command without changing the template |
| Images (render to PNG, wrap in PDF) | Text not selectable or searchable; larger files; poor printing |

## 5. Consequences

### Good
- Correct Khmer with the fonts schools already know (Khmer OS is the usual government font).
- One template (HTML + CSS) for the screen and the PDF; print CSS handles A4.
- Fast enough: a class of 45 in under 1 s on this PC.

### Costs and risks
- The worker image grows (~150 MB for Chromium + fonts) and gets a browser to keep patched (image scan in CI, Dependabot).
- CPU at results time: a class PDF uses about one core-second. PDFs are made on request (not for every student at publish), one student's PDF only once; class PDFs are jobs with the per-pod limit above. Measured again in S5-T11.
- A Chromium process is started by Java: the command line, time limit and clean-up are in one small class with tests.

## 6. Follow-ups

- [x] PM: approve this ADR — approved 2026-12-09.
- [ ] A Khmer reader checks the sample text (RA-1-06 native-speaker review).
- [ ] PM: an official report book (anonymized) to copy its layout and wording (S5-T12).
- [ ] Add the Khmer rendering risk to the risk register.
- [x] Worker image: `chrome-headless-shell` + `fonts-khmeros` (S5-T06). Done as a second build target
  (`--target worker` → image `school-sms-worker`); the API image (`--target api`) has no browser. Chrome for Testing
  pinned to **159.0.8154.6** (`ARG CHROME_HEADLESS_SHELL_VERSION`, the version the tests ran with); CI's backend job
  downloads the same version and runs the real render test.
- [x] Sandbox (S5-T06): the worker pod runs non-root with a read-only root filesystem, no capabilities and the
  RuntimeDefault seccomp profile; Chromium's own sandbox cannot start there, so the worker passes `--no-sandbox`
  (`worker.pdfNoSandbox` in the Helm values). The isolation is the pod settings above plus the page itself: our
  own HTML, every value escaped, no scripts, and a Content-Security-Policy (`default-src 'none'`) that blocks every
  load. Revisit if the cluster later allows user namespaces.
- [ ] First deploy: check a report book PDF from the worker pod (fonts installed, memory within the 2 GiB limit).
