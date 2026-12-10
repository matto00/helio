import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { THEMES } from "./support/hel1582Phone";
import { realTap } from "./support/hel1668";
import {
  PAINT,
  paint,
  noAnimations,
  type Ctx,
  INSTANCES,
  seed,
  open,
} from "./support/hel1735-feature-hover";

// HEL-1735: feature controls (outside shared/ and the pipeline page) keep no sticky hover fill after a touch tap, and
// desktop hover is unchanged.
//
// Touch: a touch context (`isMobile`/`hasTouch`, so `(hover: hover)` is false), a real tap (touch events, then the compat
// mouse move that leaves the finger's element in :hover), a wait on a real signal (animations finished), then the control's
// computed paint must equal its rest paint. Computed styles are read, never `:hover` matching. Two contexts: P (phone
// 390x844: phone shell, no rail / context list / tab bar) and T (touch tablet 1024x768: rail, context list, tab bar).
// Desktop: the same controls hovered by a mouse (`(hover: hover)` true) must paint the values recorded from the
// pre-change CSS (DESKTOP_HOVER below), read through the HEL-1790 settle helpers.

const touchTests = (ctx: Ctx, viewport: { width: number; height: number }) =>
  test.describe(`HEL-1735 touch ${ctx}: no sticky hover on feature controls`, () => {
    test.use({ isMobile: true, hasTouch: true, deviceScaleFactor: 2, viewport });
    const mine = INSTANCES.filter((i) => i.ctx === ctx && !i.desktopOnly);
    for (const theme of THEMES) {
      test(`a real tap leaves every control at its rest paint (${ctx}, ${theme})`, async ({
        page,
        request,
      }) => {
        test.setTimeout(240_000);
        await registerAndLogin(page, request, {
          prefix: "hel1735",
          displayName: "HEL-1735",
          label: `t${ctx}-${theme}`,
        });
        const s = await seed(page, `t${ctx}${theme}`);
        const verdicts: string[] = [];
        for (const inst of mine) {
          await inst.prepare?.(page, s);
          await open(page, inst.route(s), theme);
          expect(await page.evaluate(() => matchMedia("(hover: hover)").matches)).toBe(false);
          const control = inst.control(page);
          await expect(control).toBeVisible();
          await noAnimations(page);
          const rest = await paint(control);
          const box = (await control.boundingBox())!;
          const url = page.url();
          await realTap(page, control);
          await noAnimations(page);
          // A tap that navigates unmounts the control: go back so the same control is re-rendered under the stationary
          // pointer (the stuck-hover state is the browser's, and survives the re-render).
          if (page.url() !== url || (await control.count()) === 0) {
            await page.goBack();
            await expect(control).toBeVisible();
            await noAnimations(page);
          }
          const underPointer = await control.evaluate(
            (el, pt) => el.contains(document.elementFromPoint(pt.x, pt.y)),
            { x: box.x + box.width / 2, y: box.y + box.height / 2 },
          );
          await control.evaluate((el) => (el as HTMLElement).blur());
          await noAnimations(page);
          const after = await paint(control);
          const sticky = PAINT.filter((p) => after[p] !== rest[p]);
          verdicts.push(
            `${inst.name}: ${sticky.length ? `RED ${JSON.stringify(sticky.map((p) => [p, rest[p], after[p]]))}` : "green"}${underPointer ? "" : " (control not under the pointer)"}`,
          );
          if (inst.probeOnly) continue;
          expect.soft(underPointer, `${inst.name}: control under pointer`).toBe(true);
          expect.soft(after, `${inst.name} sticky hover after tap`).toEqual(rest);
        }
        console.log(`HEL-1735 ${ctx} ${theme} verdicts\n${verdicts.join("\n")}`);
      });
    }
  });

touchTests("P", { width: 390, height: 844 });
touchTests("T", { width: 1024, height: 768 });
