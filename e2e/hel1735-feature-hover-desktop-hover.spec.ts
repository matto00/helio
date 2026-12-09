import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { THEMES } from "./support/hel1582Phone";
import { settleToHover, settleToRest, trackPointer } from "./support/hel1790Rest";
import { type Paint, paint, INSTANCES, seed, open } from "./support/hel1735-feature-hover";

// HEL-1735: feature controls (outside shared/ and the pipeline page) keep no sticky hover fill after a touch tap, and
// desktop hover is unchanged.
//
// Touch: a touch context (`isMobile`/`hasTouch`, so `(hover: hover)` is false), a real tap (touch events, then the compat
// mouse move that leaves the finger's element in :hover), a wait on a real signal (animations finished), then the control's
// computed paint must equal its rest paint. Computed styles are read, never `:hover` matching. Two contexts: P (phone
// 390x844: phone shell, no rail / context list / tab bar) and T (touch tablet 1024x768: rail, context list, tab bar).
// Desktop: the same controls hovered by a mouse (`(hover: hover)` true) must paint the values recorded from the
// pre-change CSS (DESKTOP_HOVER below), read through the HEL-1790 settle helpers.

// Hover paint of each named control on desktop (hover: hover). Recorded from the pre-redesign CSS, then re-recorded for
// the two controls the flat redesign moved: T1 (the active tab no longer washes, so the instance is an inactive tab) and
// P3 (Settings is flat on the canvas now, so its add-colour wash is the rung for the page backdrop).
const DESKTOP_HOVER: Record<string, Record<string, Paint>> = {
  dark: {
    "P1 home card": {
      backgroundColor: "rgb(26, 24, 22)",
      borderTopColor: "rgba(242, 239, 233, 0.18)",
      borderLeftColor: "rgba(242, 239, 233, 0.18)",
      color: "rgb(242, 239, 233)",
      outlineColor: "rgb(242, 239, 233)",
      textDecorationLine: "none",
      filter: "none",
      transform: "none",
      boxShadow: "rgba(0, 0, 0, 0.3) 0px 1px 2px 0px, rgba(0, 0, 0, 0.5) 0px 8px 24px -12px",
      opacity: "1",
    },
    "P2 sources list row": {
      backgroundColor: "rgb(35, 32, 25)",
      borderTopColor: "rgb(128, 128, 128)",
      borderLeftColor: "rgb(128, 128, 128)",
      color: "rgb(242, 239, 233)",
      outlineColor: "rgb(242, 239, 233)",
      textDecorationLine: "none",
      filter: "none",
      transform: "none",
      boxShadow: "none",
      opacity: "1",
    },
    "P3 settings add color": {
      backgroundColor: "rgb(35, 32, 25)",
      borderTopColor: "rgba(242, 239, 233, 0.18)",
      borderLeftColor: "rgba(242, 239, 233, 0.18)",
      color: "rgb(242, 239, 233)",
      outlineColor: "rgb(242, 239, 233)",
      textDecorationLine: "none",
      filter: "none",
      transform: "none",
      boxShadow: "none",
      opacity: "1",
    },
    "P4 command bar logo": {
      backgroundColor: "rgb(38, 35, 32)",
      borderTopColor: "rgb(242, 239, 233)",
      borderLeftColor: "rgb(242, 239, 233)",
      color: "rgb(242, 239, 233)",
      outlineColor: "rgb(242, 239, 233)",
      textDecorationLine: "none",
      filter: "none",
      transform: "none",
      boxShadow: "none",
      opacity: "1",
    },
    "T1 inactive dashboard tab": {
      backgroundColor: "rgb(38, 35, 32)",
      borderTopColor: "rgb(242, 239, 233)",
      borderLeftColor: "rgb(242, 239, 233)",
      color: "rgb(242, 239, 233)",
      outlineColor: "rgb(242, 239, 233)",
      textDecorationLine: "none",
      filter: "none",
      transform: "none",
      boxShadow: "none",
      opacity: "1",
    },
    "T2 context-list selected dashboard row": {
      backgroundColor: "rgb(38, 35, 32)",
      borderTopColor: "rgba(0, 0, 0, 0)",
      borderLeftColor: "rgba(0, 0, 0, 0)",
      color: "rgb(242, 239, 233)",
      outlineColor: "rgb(242, 239, 233)",
      textDecorationLine: "none",
      filter: "none",
      transform: "none",
      boxShadow: "none",
      opacity: "1",
    },
    "T3 rail item (Data Sources)": {
      backgroundColor: "rgb(38, 35, 32)",
      borderTopColor: "rgb(242, 239, 233)",
      borderLeftColor: "rgb(242, 239, 233)",
      color: "rgb(242, 239, 233)",
      outlineColor: "rgb(242, 239, 233)",
      textDecorationLine: "none",
      filter: "none",
      transform: "none",
      boxShadow: "none",
      opacity: "1",
    },
    "T4 sources list row": {
      backgroundColor: "rgb(35, 32, 25)",
      borderTopColor: "rgb(128, 128, 128)",
      borderLeftColor: "rgb(128, 128, 128)",
      color: "rgb(242, 239, 233)",
      outlineColor: "rgb(242, 239, 233)",
      textDecorationLine: "none",
      filter: "none",
      transform: "none",
      boxShadow: "none",
      opacity: "1",
    },
    "T5 rail logo": {
      backgroundColor: "rgb(38, 35, 32)",
      borderTopColor: "rgb(242, 239, 233)",
      borderLeftColor: "rgb(242, 239, 233)",
      color: "rgb(242, 239, 233)",
      outlineColor: "rgb(242, 239, 233)",
      textDecorationLine: "underline",
      filter: "none",
      transform: "none",
      boxShadow: "none",
      opacity: "1",
    },
  },
  light: {
    "P1 home card": {
      backgroundColor: "rgb(253, 252, 250)",
      borderTopColor: "rgba(33, 29, 25, 0.2)",
      borderLeftColor: "rgba(33, 29, 25, 0.2)",
      color: "rgb(33, 29, 25)",
      outlineColor: "rgb(33, 29, 25)",
      textDecorationLine: "none",
      filter: "none",
      transform: "none",
      boxShadow:
        "rgba(33, 29, 25, 0.05) 0px 1px 2px 0px, rgba(33, 29, 25, 0.14) 0px 8px 24px -12px",
      opacity: "1",
    },
    "P2 sources list row": {
      backgroundColor: "rgb(255, 255, 255)",
      borderTopColor: "rgb(128, 128, 128)",
      borderLeftColor: "rgb(128, 128, 128)",
      color: "rgb(33, 29, 25)",
      outlineColor: "rgb(33, 29, 25)",
      textDecorationLine: "none",
      filter: "none",
      transform: "none",
      boxShadow: "none",
      opacity: "1",
    },
    "P3 settings add color": {
      backgroundColor: "rgb(255, 255, 255)",
      borderTopColor: "rgba(33, 29, 25, 0.2)",
      borderLeftColor: "rgba(33, 29, 25, 0.2)",
      color: "rgb(33, 29, 25)",
      outlineColor: "rgb(33, 29, 25)",
      textDecorationLine: "none",
      filter: "none",
      transform: "none",
      boxShadow: "none",
      opacity: "1",
    },
    "P4 command bar logo": {
      backgroundColor: "rgb(239, 236, 230)",
      borderTopColor: "rgb(33, 29, 25)",
      borderLeftColor: "rgb(33, 29, 25)",
      color: "rgb(33, 29, 25)",
      outlineColor: "rgb(33, 29, 25)",
      textDecorationLine: "none",
      filter: "none",
      transform: "none",
      boxShadow: "none",
      opacity: "1",
    },
    "T1 inactive dashboard tab": {
      backgroundColor: "rgb(255, 255, 255)",
      borderTopColor: "rgb(33, 29, 25)",
      borderLeftColor: "rgb(33, 29, 25)",
      color: "rgb(33, 29, 25)",
      outlineColor: "rgb(33, 29, 25)",
      textDecorationLine: "none",
      filter: "none",
      transform: "none",
      boxShadow: "none",
      opacity: "1",
    },
    "T2 context-list selected dashboard row": {
      backgroundColor: "color(srgb 0.976471 0.45098 0.0862745 / 0.26)",
      borderTopColor: "rgba(0, 0, 0, 0)",
      borderLeftColor: "rgba(0, 0, 0, 0)",
      color: "rgb(33, 29, 25)",
      outlineColor: "rgb(33, 29, 25)",
      textDecorationLine: "none",
      filter: "none",
      transform: "none",
      boxShadow: "none",
      opacity: "1",
    },
    "T3 rail item (Data Sources)": {
      backgroundColor: "rgb(255, 255, 255)",
      borderTopColor: "rgb(33, 29, 25)",
      borderLeftColor: "rgb(33, 29, 25)",
      color: "rgb(33, 29, 25)",
      outlineColor: "rgb(33, 29, 25)",
      textDecorationLine: "none",
      filter: "none",
      transform: "none",
      boxShadow: "none",
      opacity: "1",
    },
    "T4 sources list row": {
      backgroundColor: "rgb(255, 255, 255)",
      borderTopColor: "rgb(128, 128, 128)",
      borderLeftColor: "rgb(128, 128, 128)",
      color: "rgb(33, 29, 25)",
      outlineColor: "rgb(33, 29, 25)",
      textDecorationLine: "none",
      filter: "none",
      transform: "none",
      boxShadow: "none",
      opacity: "1",
    },
    "T5 rail logo": {
      backgroundColor: "rgb(255, 255, 255)",
      borderTopColor: "rgb(33, 29, 25)",
      borderLeftColor: "rgb(33, 29, 25)",
      color: "rgb(33, 29, 25)",
      outlineColor: "rgb(33, 29, 25)",
      textDecorationLine: "underline",
      filter: "none",
      transform: "none",
      boxShadow: "none",
      opacity: "1",
    },
  },
};

const DESKTOP_VIEWPORT = {
  P: { width: 390, height: 844 },
  T: { width: 1280, height: 800 },
} as const;

for (const ctx of ["P", "T"] as const)
  test.describe(`HEL-1735 desktop ${ctx}: hover unchanged`, () => {
    test.use({ viewport: DESKTOP_VIEWPORT[ctx] });
    const mine = INSTANCES.filter((i) => i.ctx === ctx);
    for (const theme of THEMES) {
      test(`a mouse hover paints the recorded values (${ctx}, ${theme})`, async ({
        page,
        request,
      }) => {
        test.setTimeout(240_000);
        await trackPointer(page);
        await registerAndLogin(page, request, {
          prefix: "hel1735",
          displayName: "HEL-1735",
          label: `d${ctx}-${theme}`,
        });
        const s = await seed(page, `d${ctx}${theme}`);
        const recorded: Record<string, Paint> = {};
        for (const inst of mine) {
          await inst.prepare?.(page, s);
          await open(page, inst.route(s), theme);
          expect(await page.evaluate(() => matchMedia("(hover: hover)").matches)).toBe(true);
          const control = inst.control(page);
          await expect(control).toBeVisible();
          await page.mouse.move(1, 1);
          console.log(`HEL-1790 ${ctx} ${theme} ${inst.name}: ${await settleToRest(control)}`);
          const rest = await paint(control);
          await control.hover();
          await settleToHover(control);
          recorded[inst.name] = await paint(control);
          expect(recorded[inst.name], `${inst.name} must differ from rest on hover`).not.toEqual(
            rest,
          );
        }
        console.log(`HEL-1735 DESKTOP_HOVER ${ctx} ${theme} ${JSON.stringify(recorded)}`);
        expect(recorded).toEqual(
          Object.fromEntries(mine.map((i) => [i.name, DESKTOP_HOVER[theme][i.name]])),
        );
      });
    }
  });
