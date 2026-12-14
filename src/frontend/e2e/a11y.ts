// req: NFR-USE-02, TEST-PLAN §1.1 (accessibility), QA C-2 — automated WCAG 2.1 AA check of a page with axe-core.
// Fails on every violation of impact "serious" or "critical"; "moderate" and "minor" ones are attached to the report
// (and printed) without failing, so they can be fixed over time. No rule is disabled globally: a third-party element
// that cannot be fixed here is excluded by selector at the call site, with a comment saying why.
import AxeBuilder from "@axe-core/playwright";
import { expect, type Page, test } from "@playwright/test";

/** WCAG 2.0 and 2.1, levels A and AA (TEST-PLAN §1.1). */
const WCAG_21_AA = ["wcag2a", "wcag2aa", "wcag21a", "wcag21aa"];
const BLOCKING = new Set(["serious", "critical"]);

type Violation = Awaited<ReturnType<AxeBuilder["analyze"]>>["violations"][number];

/** One line per element: the CSS target (shadow DOM / frame parts joined with ">>>") and axe's summary. */
function describe(violations: Violation[]): string {
  return violations.map((v) => [
    `• ${v.id} (${v.impact}): ${v.help}`,
    `  ${v.helpUrl}`,
    ...v.nodes.map((n) => {
      const target = n.target.map((t) => (Array.isArray(t) ? t.join(" >>> ") : t)).join(" >>> ");
      const why = n.failureSummary?.replace(/\s+/g, " ").trim();
      return `  - ${target}${why ? `\n    ${why}` : ""}`;
    }),
  ].join("\n")).join("\n");
}

/**
 * Checks the page as it is now against WCAG 2.1 AA and fails on serious or critical violations.
 * Call it at a stable point: the page's content is shown (wait for it first). Loading skeletons are waited out here,
 * because their pulse animation changes colours while axe measures contrast.
 *
 * @param name    short page name for the report, e.g. "login" or "attendance sheet"
 * @param exclude CSS selectors of third-party elements to leave out (each call site says why)
 */
export async function expectAccessible(page: Page, name: string, exclude: string[] = []) {
  await expect(page.locator('[data-slot="skeleton"]:visible')).toHaveCount(0);

  let builder = new AxeBuilder({ page }).withTags(WCAG_21_AA);
  for (const selector of exclude) builder = builder.exclude(selector);
  const { violations } = await builder.analyze();

  const info = test.info();
  if (violations.length > 0) {
    await info.attach(`axe ${name} (${info.project.name})`, {
      body: JSON.stringify(violations, null, 2),
      contentType: "application/json",
    });
  }
  const blocking = violations.filter((v) => BLOCKING.has(v.impact ?? ""));
  const other = violations.filter((v) => !BLOCKING.has(v.impact ?? ""));
  if (other.length > 0) console.log(`axe ${name}: ${other.length} moderate / minor issue(s)\n${describe(other)}`);

  expect(blocking.length, `axe ${name} (${page.url()}): WCAG 2.1 AA violations of impact serious / critical\n${
    describe(blocking)}`).toBe(0);
}
