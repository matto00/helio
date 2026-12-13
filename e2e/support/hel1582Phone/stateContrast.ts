import { type CDPSession, type Locator, type Page } from "@playwright/test";

import { forceFocusVisible } from "../forceFocusVisible";
import { settleTransitions } from "../settleTransitions";
import { readBackdrop } from "../state-surface-contrast-guard/backdrop";
import {
  classifyState,
  compositeStack,
  CONTRAST_THRESHOLD,
  contrastRatio,
  parseColor,
} from "../stateContrast.mjs";

// HEL-1582 phone state-contrast measurement (moved out of the spec by HEL-2112 to keep it under the file budget).
// HEL-2112: every state is judged against the backdrop painted WHILE that state is applied (the shared walker,
// `readBackdrop`, read after the settle and before the reset), never against a resting read: a hovered control sits in
// its hovered ancestors, and a hover wash equal to its hovered row's surface is invisible.

export interface StateReading {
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
  hovered: boolean;
}

export const readState = (locator: Locator): Promise<StateReading> =>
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
      hovered: el.matches(":hover"),
    };
  });

export interface StateResult {
  theme: string;
  control: string;
  state: "hover" | "focus" | "pressed";
  surfaceRatio: number | null;
  textRatio: number | null;
  indicatorRatio: number | null;
  /** hover state only: the control itself matched `:hover` (a pointer intercepted by another element measures nothing). */
  hovered: boolean | null;
  /** the in-state backdrop walk resolved to an opaque colour. */
  backdropResolved: boolean;
  verdict: string;
}

/** Verdicts that fail the test, naming the control: a surface/ring below its floor, an unmeasurable backdrop, or a hover
 *  that never reached the control. */
export const FAILING_VERDICTS = ["fail", "unresolved", "not-hovered"];

export async function measureControl(
  page: Page,
  client: CDPSession,
  theme: string,
  control: string,
  locator: Locator,
  out: StateResult[],
) {
  await locator.scrollIntoViewIfNeeded();
  const rest = await readState(locator);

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
    // HEL-2112 D2: the backdrop is read here, while the state is applied (ancestors in their own hovered state), before the reset.
    const bd = await readBackdrop(locator);
    await page.mouse.move(0, 0);
    await page
      .evaluate(() => (document.activeElement as HTMLElement | null)?.blur())
      .catch(() => {});
    if (clear) await clear();

    const backdropLayers = bd.layers.map((l) => parseColor(l.bg));
    const backdrop = compositeStack(
      backdropLayers.length ? backdropLayers : [parseColor("rgb(255,255,255)")],
    );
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
    // D3: an unmeasurable backdrop never passes. A surface verdict needs it only when the background changed; the text
    // and indicator ratios need the layers whenever they are read.
    const needsBackdrop = backgroundChanged || now.hasText || state === "focus";
    if (!bd.resolved && needsBackdrop) verdict = "unresolved";
    // D4: a hover that never reached the control measured nothing.
    const hovered = state === "hover" ? now.hovered : null;
    if (hovered === false) verdict = "not-hovered";
    out.push({
      theme,
      control,
      state,
      surfaceRatio,
      textRatio,
      indicatorRatio,
      hovered,
      backdropResolved: bd.resolved,
      verdict,
    });
  }
}
