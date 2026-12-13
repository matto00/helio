import { writeFileSync } from "node:fs";
import { expect, type Locator, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { settleTransitions } from "./support/settleTransitions";
import { contrastRatio, parseColor } from "./support/stateContrast.mjs";
import { AUTH, openPipeline, seedPipeline, THEMES } from "./support/hel1582Phone";
import {
  FAILING_VERDICTS,
  measureControl,
  type StateResult,
} from "./support/hel1582Phone/stateContrast";

// HEL-1582: the sheet's Modal motion, the C8 move button, the "N fields" panel, the AC4 guard-can-fail probe and the phone hover / focus / pressed contrast.
// One of the `hel1582-mobile-pipeline-*.spec.ts` parts (HEL-1789 split the spec so CI's file-level sharding can place them on
// different legs); the file-level `test.use` is repeated here exactly. The shared fixtures live in support/hel1582Phone.ts.
// HEL-2112: the measurement (support/hel1582Phone/stateContrast.ts) reads each state's backdrop while that state is applied.

test.use({
  viewport: { width: 375, height: 812 },
  isMobile: true,
  hasTouch: true,
  deviceScaleFactor: 2,
});

test.describe("HEL-1582 phone pipeline page (live)", () => {
  // ---- phone hover / focus / pressed contrast for the new controls ---------------------------------------------

  test("phone hover, focus and pressed states of the new controls clear the state-surface floor (1.10), text 4.5:1 and non-text 3:1, in both themes (and the measurement can fail)", async ({
    browser,
    baseURL,
    request,
  }) => {
    test.setTimeout(240_000);
    // HEL-1668 D5: hover fills apply only on hover-capable pointers, so hover is measured in a non-touch context at the
    // phone viewport (the touch side is covered by the hel1668 sticky-hover e2e).
    const context = await browser.newContext({
      baseURL,
      viewport: { width: 375, height: 812 },
      isMobile: false,
      hasTouch: false,
      deviceScaleFactor: 2,
    });
    const page = await context.newPage();
    try {
      await registerAndLogin(page, request, { ...AUTH, label: "contrast" });
      const pipelineId = await seedPipeline(page);
      const client = await page.context().newCDPSession(page);
      await client.send("DOM.enable");
      await client.send("CSS.enable");
      const results: StateResult[] = [];

      for (const theme of THEMES) {
        await openPipeline(page, pipelineId, theme);
        const controls: [string, Locator][] = [
          ["tab (inactive)", page.getByRole("tab", { name: "Preview" })],
          ["step row", page.locator(".spine-row__select").nth(1)],
          ["add step row", page.locator(".spine-add-row")],
          ["Dry run pill", page.getByRole("button", { name: "Dry run" })],
          ["Run pipeline pill", page.getByRole("button", { name: "Run pipeline" })],
          ["back link", page.getByRole("link", { name: "Back to pipelines" })],
          ["actions menu trigger", page.getByRole("button", { name: "Pipeline actions" })],
          ["source name button", page.locator(".spine-card__name-btn")],
          ["source menu trigger", page.getByRole("button", { name: /^Source actions for/ })],
          ["output card", page.locator(".spine-card__open")],
          ["new output button", page.getByRole("button", { name: "New output" })],
          ["schedule chip", page.getByRole("button", { name: "Add schedule" })],
        ];
        for (const [name, locator] of controls) {
          await measureControl(page, client, theme, name, locator, results);
        }
      }
      writeFileSync(
        evidencePath("HEL-1582", "phone-state-contrast.json"),
        JSON.stringify(results, null, 2),
      );
      console.table(
        results.map((r) => ({
          theme: r.theme,
          control: r.control,
          state: r.state,
          surface: r.surfaceRatio?.toFixed(3) ?? "-",
          text: r.textRatio?.toFixed(2) ?? "-",
          indicator: r.indicatorRatio?.toFixed(2) ?? "-",
          hovered: r.hovered ?? "-",
          resolved: r.backdropResolved,
          verdict: r.verdict,
        })),
      );
      const failures = results.filter(
        (r) =>
          FAILING_VERDICTS.includes(r.verdict) ||
          (r.textRatio !== null && r.textRatio < 4.5) ||
          (r.indicatorRatio !== null && r.indicatorRatio < 3),
      );
      expect(
        failures.map(
          (f) =>
            `${f.theme} ${f.control} ${f.state} verdict=${f.verdict} surface=${f.surfaceRatio} text=${f.textRatio} ind=${f.indicatorRatio}`,
        ),
      ).toEqual([]);
      // HEL-1669: no exception remains -- the Run pill hover (ink on --app-accent-strong) is held to 4.5 by the
      // generic filter above; make sure that filter actually saw it, in both themes.
      const runPillHover = results.filter(
        (r) => r.control === "Run pipeline pill" && r.state === "hover" && r.textRatio !== null,
      );
      expect(runPillHover.map((r) => r.theme).sort()).toEqual([...THEMES].sort());

      // Mutation: a hover wash identical to the backdrop must read as "nothing changed" (a failing verdict).
      await openPipeline(page, pipelineId, "dark");
      await page.addStyleTag({
        content:
          ".mobile-tabs__tab:hover { background: transparent !important; color: var(--app-text-muted) !important; }",
      });
      const mutated: StateResult[] = [];
      await measureControl(
        page,
        client,
        "dark",
        "tab (mutated)",
        page.getByRole("tab", { name: "Runs" }),
        mutated,
      );
      expect(mutated.find((m) => m.state === "hover")?.verdict).toBe("fail");

      // HEL-2112 hovered-ancestor mutation: the row hover gets the same raised surface as its select button's hover,
      // so the hovered select is invisible (1.00) against its HOVERED row. Read against the resting backdrop it
      // would pass (raised vs --app-bg); only a backdrop read while hovered fails it.
      for (const theme of THEMES) {
        await openPipeline(page, pipelineId, theme);
        await page.addStyleTag({
          content:
            "@media (hover: hover) { .spine-row:hover { background: var(--app-surface-raised) !important; } }",
        });
        const rowMutated: StateResult[] = [];
        await measureControl(
          page,
          client,
          theme,
          "step row (hovered-row mutation)",
          page.locator(".spine-row:not(.spine-row--selected) .spine-row__select").first(),
          rowMutated,
        );
        const rowHover = rowMutated.find((m) => m.state === "hover");
        expect(rowHover?.hovered, `${theme}: the mutated step row select was hovered`).toBe(true);
        expect(rowHover?.verdict, `${theme}: step row (hovered-row mutation) hover verdict`).toBe(
          "fail",
        );
      }
    } finally {
      await context.close();
    }
  });

  test("HEL-1669: the Dry run hover is distinct from its rest fill (>= 1.10) and the Run pill rests on --app-accent / hovers on --app-accent-strong, in both themes", async ({
    browser,
    baseURL,
    request,
  }) => {
    test.setTimeout(120_000);
    // HEL-1668 D5: hover fills apply only on hover-capable pointers, so hover is measured in a non-touch context at the
    // phone viewport (the touch side is covered by the hel1668 sticky-hover e2e).
    const context = await browser.newContext({
      baseURL,
      viewport: { width: 375, height: 812 },
      isMobile: false,
      hasTouch: false,
      deviceScaleFactor: 2,
    });
    const page = await context.newPage();
    try {
      await registerAndLogin(page, request, { ...AUTH, label: "hover-distinct" });
      const pipelineId = await seedPipeline(page);
      const bgOf = (locator: Locator) =>
        locator.evaluate((el) => getComputedStyle(el).backgroundColor);
      const token = (name: string) =>
        page.evaluate((n) => {
          const probe = document.createElement("div");
          probe.style.background = `var(${n})`;
          document.body.appendChild(probe);
          const v = getComputedStyle(probe).backgroundColor;
          probe.remove();
          return v;
        }, name);
      const numbers: Record<string, unknown> = {};
      for (const theme of THEMES) {
        await openPipeline(page, pipelineId, theme);
        const dry = page.getByRole("button", { name: "Dry run" });
        const run = page.getByRole("button", { name: "Run pipeline" });

        const dryRest = await bgOf(dry);
        await dry.hover({ force: true });
        await settleTransitions(page);
        const dryHover = await bgOf(dry);
        await page.mouse.move(0, 0);
        await settleTransitions(page);
        const dryVsRest = contrastRatio(parseColor(dryHover), parseColor(dryRest));

        const runRest = await bgOf(run);
        await run.hover({ force: true });
        await settleTransitions(page);
        const runHover = await bgOf(run);
        await page.mouse.move(0, 0);

        numbers[theme] = { dryRest, dryHover, dryVsRest, runRest, runHover };
        expect(dryVsRest, `${theme}: Dry run hover vs rest`).toBeGreaterThanOrEqual(1.1);
        expect(runRest, `${theme}: Run pill rest is --app-accent`).toBe(
          await token("--app-accent"),
        );
        expect(runHover, `${theme}: Run pill hover is --app-accent-strong`).toBe(
          await token("--app-accent-strong"),
        );
      }
      console.log(JSON.stringify(numbers, null, 2));
    } finally {
      await context.close();
    }
  });
});
