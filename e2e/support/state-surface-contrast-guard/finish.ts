import { expect, type Page } from "@playwright/test";
import { CONTRAST_THRESHOLD } from "../stateContrast.mjs";
import { type ElementResult } from "./backdrop";
import { type Counts } from "./constants";

/** Reports counts and asserts (exemptions, failures, per-cell unresolved ceiling). */
export function finishCell(cell: string, results: ElementResult[], counts: Counts) {
  // Task 2.7 — report resolved/unresolved and pass/fail/advisory counts
  // BEFORE remediation is evaluated. Printed unconditionally so a CI log
  // always carries this even when the run is green.
  //
  // skeptic-final-1.md CR5 / skeptic-final-1B.md CR3 — "N probed" is NOT
  // the same claim as "N asserted": `advisory` verdicts gate nothing
  // (D4a — a legitimate border/outline/shadow-only design, HEL-1044's
  // call, not this ticket's). Printing pass/advisory/exempt as a fraction
  // of probed makes that bound legible at the point a reader meets the
  // number, rather than requiring them to cross-reference the `advisory`
  // field themselves.
  const assertedFraction = (
    ((counts.pass + counts.fail) / Math.max(1, results.length)) *
    100
  ).toFixed(0);
  console.log(
    `[HEL-866 guard] elements probed: ${results.length}, resolved=${counts.resolved}, ` +
      `unresolved=${counts.unresolved}, pass=${counts.pass}, fail=${counts.fail}, ` +
      `advisory=${counts.advisory} — ${assertedFraction}% of probes are pass/fail-ASSERTED ` +
      `(the rest is advisory: a channel other than background conveyed the state, gates nothing here).`,
  );

  // HEL-1649: opt-in per-probe ratio dump (`HEL_GUARD_LOG_RATIOS=1`) so a before/after ratio table can be recorded.
  if (process.env.HEL_GUARD_LOG_RATIOS === "1") {
    for (const r of results) {
      console.log(
        `[HEL-866 ratio] [${r.theme}] ${r.view} :: ${r.desc} (${r.forced}) ${r.verdict} ratio=${r.ratio ?? "n/a"}`,
      );
    }
  }

  // Task 2.7 — "any exemption is a reviewed diff entry with a written
  // reason", never a bulk allowlist. The entries in isExempt below are the ONLY exemptions
  // in this run, each independently confirmed by reading the real
  // component CSS, not guessed:
  //   1. `.accent-picker__swatch` (Settings, accent colour picker) — its
  //      hover feedback is `transform: scale(1.15)` (AccentPicker.css).
  //      Transform is a real, deliberate, visible state channel; this
  //      guard's D4a classifier (background/border/outline/box-shadow,
  //      per design.md) does not measure it, so it reads as "nothing
  //      changed" — a guard LIMITATION (routed as a D6 finding in the
  //      PR), not an app defect.
  //   2. The command-palette result row for the query's only/default
  //      match, and 3. AddSourceModal's default-selected "REST API" type
  //      tab — both already carry `[data-active="true"]`/`--selected`
  //      styling identical to their `:hover` styling AT REST (before any
  //      interaction), so hovering produces no INCREMENTAL change. The
  //      element is not silent — it already shows the state visually —
  //      this is a before/after-diff probe limitation for an
  //      already-active resting state, not the D4a "conveys nothing at
  //      all" absence this guard exists to catch.
  //   (A fourth, `.pipeline-detail-page__tab`, the river view's Steps/Outputs tab strip, was exempted here until
  //   HEL-1582 deleted that strip. The phone's own tabs are at 375px, outside this 1440px guard; their hover is
  //   measured by e2e/hel1582-mobile-pipeline-*.spec.ts.)
  // evaluation-1.md CR5 / evaluation-2.md CR9 — keyed on STABLE IDENTITY
  // (the `[class]` token `describeElement` always emits), never on
  // `#index`: an ordinal shifts if any element upstream in DOM order
  // changes, which would silently exempt a different, unrelated element
  // next time — the curated-allowlist failure mode AC5 exists to forbid,
  // arriving by accident rather than by intent. All exemptions below key
  // on the bracketed `[class]` token (never rendered text), matching what
  // files-modified.md documents — evaluation-2.md CR9 caught a real drift
  // where two of the original three still matched on text.
  const isExempt = (r: ElementResult) =>
    r.forced === "hover" &&
    (r.desc.includes("[accent-picker__swatch]") ||
      r.desc.includes("[command-palette__item]") ||
      r.desc.includes("[add-source-modal__type-btn]") ||
      // HEL-1649 (owner ruling C1/C2): the glass bottom nav's tab HOVER is exempt -- glass is a DESIGN.md section 0.2
      // carve-out, touch-first, its hover design deferred to HEL-1801. Its focus stays asserted (hover-only).
      r.desc.includes("[bottom-nav__tab]") ||
      // HEL-1805 (owner ruling C2): the connectors table's scroll region (`div[role=region]`, focusable only while the
      // table overflows, so it appears at 768/390) is a scroll CONTAINER, not a hover control: it has no hover
      // affordance by design and a hover state on a pane the pointer merely crosses would be noise. Hover-only (the
      // `r.forced === "hover"` guard above); its focus ring stays asserted. Keyed on the class token.
      r.desc.includes("[connectors-page__scroll]") ||
      // HEL-2030 (flat-panels redesign): the ACTIVE dashboard tab's name button gets no hover wash. The active tab is
      // the page's current location (aria-selected, raised to the command bar's surface, 2px accent top edge, medium
      // weight), so hovering it has nothing to preview and selecting it does nothing; the old wash covered only the
      // name (the close control is a sibling), leaving the raised tab half-shaded. Narrow on purpose: it needs BOTH
      // the tab button's class token AND `[current]` (aria-selected="true"), so every other current/selected control
      // stays asserted. This guard's fixture has only the one (active) tab, so an inactive tab's whole-tab hover wash is
      // covered elsewhere: hel1735-feature-hover ("T: hover unchanged") and DashboardTabBar.css.test.ts.
      (r.desc.includes("[dashboard-tab__button]") && r.desc.includes("[current]")));

  const failures = results.filter((r) => r.verdict === "fail" && !isExempt(r));
  const exempted = results.filter((r) => r.verdict === "fail" && isExempt(r));
  if (exempted.length > 0) {
    console.log(
      `[HEL-866 guard] ${exempted.length} reviewed exemption(s) applied (see the isExempt comment above):\n` +
        exempted.map((f) => `  [${f.theme}] ${f.view} :: ${f.desc} (${f.forced})`).join("\n"),
    );
  }
  if (failures.length > 0) {
    // A CI-caught real regression (a `ratio=n/a` failure that reached
    // this line unactionably) is what prompted naming the two cases
    // "n/a" actually means, right in the failure line: `classifyState`
    // only ever returns a null ratio via its `!backgroundChanged`
    // branch, so "n/a" ALWAYS means "nothing this guard tracks changed
    // at all" (D4a) — never an unmeasurable-but-real backdrop. A reader
    // should not have to re-derive that from the source.
    const lines = failures.map((f) => {
      const ratioText =
        f.ratio === null
          ? "ratio=n/a (no background/border/outline/box-shadow change detected at all — D4a absence, not an unmeasurable backdrop)"
          : `ratio=${f.ratio}`;
      return `  [${f.theme}] ${f.view} :: ${f.desc} (${f.forced}) — ${ratioText}`;
    });
    throw new Error(
      `HEL-866 guard: ${failures.length} state(s) failed the ${CONTRAST_THRESHOLD} contrast threshold:\n${lines.join("\n")}`,
    );
  }

  // Ceiling check (task 2.7): an unresolved fraction this large means the walk itself is
  // defective, not that the tree needs exemptions. Per cell since HEL-1288 (stricter than the
  // old run-wide check), logged so the fraction is recorded in CI.
  const unresolvedFraction = counts.unresolved / Math.max(1, counts.resolved + counts.unresolved);
  console.log(`[HEL-866 guard] cell "${cell}" unresolvedFraction=${unresolvedFraction.toFixed(3)}`);
  expect(unresolvedFraction).toBeLessThan(0.5);
}

/** Polls the persisted recents until `kind`/`id` is recorded WITH a resolved title. */
export async function expectRecentRecorded(page: Page, kind: string, id: string) {
  await expect
    .poll(
      () =>
        page.evaluate(
          ({ k, i }) => {
            try {
              const list = JSON.parse(window.localStorage.getItem("helio.recentVisits") ?? "[]");
              const e = Array.isArray(list)
                ? list.find((x: { kind: string; id: string }) => x.kind === k && x.id === i)
                : undefined;
              return typeof e?.title === "string" && e.title.length > 0;
            } catch {
              return false;
            }
          },
          { k: kind, i: id },
        ),
      { timeout: 15_000 },
    )
    .toBe(true);
}
