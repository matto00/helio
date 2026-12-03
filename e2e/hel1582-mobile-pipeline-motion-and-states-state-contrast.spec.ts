import { writeFileSync } from "node:fs";
import { type CDPSession, expect, type Locator, type Page, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { forceFocusVisible } from "./support/forceFocusVisible";
import { settleTransitions } from "./support/settleTransitions";
import {
  classifyState,
  compositeStack,
  CONTRAST_THRESHOLD,
  contrastRatio,
  parseColor,
} from "./support/stateContrast.mjs";
import { AUTH, openPipeline, seedPipeline, THEMES } from "./support/hel1582Phone";

// HEL-1582: the sheet's Modal motion, the C8 move button, the "N fields" panel, the AC4 guard-can-fail probe and the phone hover / focus / pressed contrast.
// One of the `hel1582-mobile-pipeline-*.spec.ts` parts (HEL-1789 split the spec so CI's file-level sharding can place them on
// different legs); the file-level `test.use` is repeated here exactly. The shared fixtures live in support/hel1582Phone.ts.

test.use({
  viewport: { width: 375, height: 812 },
  isMobile: true,
  hasTouch: true,
  deviceScaleFactor: 2,
});

test.describe("HEL-1582 phone pipeline page (live)", () => {
  // ---- phone hover / focus / pressed contrast for the new controls ---------------------------------------------

  interface StateReading {
    ownBg: string;
    afterBg: string;
    beforeBg: string;
    color: string;
    outlineColor: string;
    outlineStyle: string;
    outlineWidth: string;
    boxShadow: string;
    borderColor: string;
    hasText: boolean;
  }
  const readState = (locator: Locator): Promise<StateReading> =>
    locator.evaluate((el) => {
      const own = getComputedStyle(el);
      return {
        ownBg: own.backgroundColor,
        afterBg: getComputedStyle(el, "::after").backgroundColor,
        beforeBg: getComputedStyle(el, "::before").backgroundColor,
        color: own.color,
        outlineColor: own.outlineColor,
        outlineStyle: own.outlineStyle,
        outlineWidth: own.outlineWidth,
        boxShadow: own.boxShadow,
        borderColor: own.borderColor,
        hasText: (el.textContent ?? "").trim().length > 0,
      };
    });
  const readBackdrop = (locator: Locator): Promise<string[]> =>
    locator.evaluate((el) => {
      const layers: string[] = [];
      let node: Element | null = el.parentElement;
      while (node) {
        const bg = getComputedStyle(node).backgroundColor;
        if (bg && bg !== "rgba(0, 0, 0, 0)" && bg !== "transparent") {
          layers.push(bg);
          if (/^rgb\(/.test(bg.trim())) break;
        }
        node = node.parentElement;
      }
      return layers;
    });

  interface StateResult {
    theme: string;
    control: string;
    state: "hover" | "focus" | "pressed";
    surfaceRatio: number | null;
    textRatio: number | null;
    indicatorRatio: number | null;
    verdict: string;
  }

  async function measureControl(
    page: Page,
    client: CDPSession,
    theme: string,
    control: string,
    locator: Locator,
    out: StateResult[],
  ) {
    await locator.scrollIntoViewIfNeeded();
    const rest = await readState(locator);
    const backdropLayers = (await readBackdrop(locator)).map((l) => parseColor(l));
    const backdrop = compositeStack(
      backdropLayers.length ? backdropLayers : [parseColor("rgb(255,255,255)")],
    );

    for (const state of ["hover", "focus", "pressed"] as const) {
      let clear: (() => Promise<void>) | null = null;
      if (state === "hover") {
        await locator.hover({ force: true });
      } else if (state === "focus") {
        clear = await forceFocusVisible(client, locator);
      } else {
        const marker = "data-hel1582-active";
        await locator.evaluate((el, m) => el.setAttribute(m, "1"), marker);
        const { root } = await client.send("DOM.getDocument");
        const { nodeId } = await client.send("DOM.querySelector", {
          nodeId: root.nodeId,
          selector: `[${marker}]`,
        });
        await client.send("CSS.forcePseudoState", { nodeId, forcedPseudoClasses: ["active"] });
        clear = async () => {
          await client
            .send("CSS.forcePseudoState", { nodeId, forcedPseudoClasses: [] })
            .catch(() => {});
          await locator.evaluate((el, m) => el.removeAttribute(m), marker).catch(() => {});
        };
      }
      await settleTransitions(page);
      const now = await readState(locator);
      await page.mouse.move(0, 0);
      await page
        .evaluate(() => (document.activeElement as HTMLElement | null)?.blur())
        .catch(() => {});
      if (clear) await clear();

      const ownChanged = now.ownBg !== rest.ownBg;
      const afterChanged = now.afterBg !== rest.afterBg && parseColor(now.afterBg).a > 0;
      const beforeChanged = now.beforeBg !== rest.beforeBg;
      const backgroundChanged = ownChanged || afterChanged || beforeChanged;
      const otherChanged =
        now.boxShadow !== rest.boxShadow ||
        now.borderColor !== rest.borderColor ||
        now.outlineColor !== rest.outlineColor ||
        now.outlineWidth !== rest.outlineWidth;

      const stateLayer = parseColor(
        ownChanged ? now.ownBg : afterChanged ? now.afterBg : now.beforeBg,
      );
      const surface = backgroundChanged
        ? compositeStack([stateLayer, ...backdropLayers])
        : compositeStack([parseColor(now.ownBg), ...backdropLayers]);
      let verdict = "n/a";
      let surfaceRatio: number | null = null;
      // The app declares no pressed (:active) style: "pressed" is recorded, and judged only when a style exists
      // (a pressed wash that does change must clear the same floor); hover must always change something.
      if (state === "pressed" && !backgroundChanged && !otherChanged) {
        verdict = "none-declared";
      } else if (state !== "focus") {
        const res = classifyState({
          backgroundChanged,
          otherChannelChanged: otherChanged,
          backdrop,
          stateColor: backgroundChanged ? surface : backdrop,
          threshold: CONTRAST_THRESHOLD,
        });
        verdict = res.verdict;
        surfaceRatio = res.ratio;
      }
      const textRatio = now.hasText
        ? contrastRatio(compositeStack([parseColor(now.color), surface]), surface)
        : null;
      let indicatorRatio: number | null = null;
      if (state === "focus") {
        const ringVisible = now.outlineStyle !== "none" && parseFloat(now.outlineWidth) > 0;
        const ring = ringVisible ? parseColor(now.outlineColor) : parseColor(now.borderColor);
        indicatorRatio = contrastRatio(compositeStack([ring, ...backdropLayers]), backdrop);
        verdict = indicatorRatio >= 3 ? "pass" : "fail";
      }
      out.push({ theme, control, state, surfaceRatio, textRatio, indicatorRatio, verdict });
    }
  }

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
          verdict: r.verdict,
        })),
      );
      const failures = results.filter(
        (r) =>
          r.verdict === "fail" ||
          (r.textRatio !== null && r.textRatio < 4.5) ||
          (r.indicatorRatio !== null && r.indicatorRatio < 3),
      );
      expect(
        failures.map(
          (f) =>
            `${f.theme} ${f.control} ${f.state} surface=${f.surfaceRatio} text=${f.textRatio} ind=${f.indicatorRatio}`,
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
