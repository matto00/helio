import { expect, test } from "@playwright/test";
import { attachApiRequestCounter } from "../apiRequestCounter";
import { registerAndLogin } from "../auth";
import { evidencePath } from "../evidencePath";
import { cells } from "../nightly";
import { settleTransitions } from "../settleTransitions";
import { CASES } from "./cases";
import {
  VIEWPORTS,
  expectBounded,
  expectUnderRateLimit,
  injectHidden,
  listPositioned,
  measure,
  settleAnimations,
} from "./measure";
import { AUTH, seed } from "./seed";

/**
 * One spec file per modal group (HEL-1778 precedent: no single heavy file; each test registers its own user and
 * stays far under the per-user /api rate limit, which is never raised for this guard).
 * Per viewport and theme, every listed case is measured natural and with an injected hidden element.
 */
export function registerModalScrollSuite(group: string, ids: string[], withPopover = false): void {
  const cases = CASES.filter((c) => ids.includes(c.id));
  if (cases.length !== ids.length) throw new Error(`unknown modal case id in ${group}`);
  // One theme per size on pull requests, the smallest phone and desktop: geometry does not depend on the theme, and
  // 375 wraps more than 390. The nightly run holds the other four cells.
  const [phone, desktop] = VIEWPORTS;
  const wider = { width: 390, height: 844 } as const;
  // sweep: smallest phone and desktop layouts
  for (const [vp, theme] of cells<readonly [{ width: number; height: number }, "light" | "dark"]>(
    [
      [phone, "dark"],
      [desktop, "light"],
    ],
    [
      [phone, "light"],
      [wider, "light"],
      [wider, "dark"],
      [desktop, "dark"],
    ],
  )) {
    // A cell that would skip itself (no reachable modal) is left out of the nightly run, where a skip fails it.
    const reachable = cases.some((c) => (vp.width >= 1000 ? !c.phoneOnly : !c.desktopOnly));
    const tag = reachable ? ["@nightly"] : [];
    test.describe(
      `HEL-1774 modal scroll extent (${group}): ${vp.width}x${vp.height}, ${theme}`,
      { tag },
      () => {
        test.use({ viewport: vp, actionTimeout: 15_000 });
        test.setTimeout(180_000);

        test("every modal in the group ends at its content, natural and with an injected hidden element", async ({
          page,
          request,
        }) => {
          const applicable = cases.filter((c) =>
            vp.width >= 1000 ? !c.phoneOnly : !c.desktopOnly,
          );
          test.skip(
            applicable.length === 0,
            `no modal of group ${group} is reachable at ${vp.width}px (desktop-only cases)`,
          );
          const counter = attachApiRequestCounter(page);
          await registerAndLogin(page, request, {
            ...AUTH,
            label: `${group}-${vp.width}-${theme}`,
          });
          const s = await seed(page);
          const failures: string[] = [];
          for (const c of cases) {
            if (c.desktopOnly && vp.width < 1000) continue;
            if (c.phoneOnly && vp.width >= 1000) continue;
            const label = `${c.id} ${vp.width}x${vp.height} ${theme}`;
            await test.step(`${c.id} natural`, async () => {
              const d = await c.open(page, s, theme);
              await settleTransitions(page);
              const g = await measure(d);
              console.log(`[HEL-1774 natural] ${label} ${JSON.stringify(g)}`);
              try {
                expectBounded(g, `${label} natural`);
              } catch (e) {
                failures.push((e as Error).message.split("\n")[0]);
              }
              await settleAnimations(d);
              await page.evaluate(
                () => new Promise<void>((resolve) => requestAnimationFrame(() => resolve())),
              );
              console.log(`[HEL-1774 abs] ${label} ${JSON.stringify(await listPositioned(d))}`);
              await injectHidden(d);
              const gi = await measure(d);
              console.log(`[HEL-1774 injected] ${label} ${JSON.stringify(gi)}`);
              await page.screenshot({
                path: evidencePath("HEL-1774", `${c.id}-${vp.width}-${theme}.png`),
              });
              try {
                expectBounded(gi, `${label} injected`);
              } catch (e) {
                failures.push((e as Error).message.split("\n")[0]);
              }
            });
          }
          await expectUnderRateLimit(counter, `${group} ${vp.width} ${theme}`);
          expect(failures, failures.join("\n")).toEqual([]);
        });
      },
    );
  }

  if (!withPopover) return;
  // GUARD, not a discriminator (green with and without the rule). A popover portalled out of a modal (Select's
  // `position: fixed` listbox) must open exactly where it did before the body became positioned: `position: relative`
  // is not a containing block for fixed descendants. Measured at rest as the listbox's gap to its trigger; the same
  // rects are logged on unfixed CSS and under the fix (design.md Resolution).
  // sweep: smallest phone and desktop layouts
  for (const vp of VIEWPORTS) {
    test.describe(`HEL-1774 popover inside a modal: ${vp.width}x${vp.height}`, () => {
      test.use({ viewport: vp, actionTimeout: 15_000 });
      test.setTimeout(120_000);

      test("the Select listbox opens adjacent to its trigger", async ({ page, request }) => {
        const counter = attachApiRequestCounter(page);
        await registerAndLogin(page, request, { ...AUTH, label: `popover-${vp.width}` });
        const s = await seed(page);
        const schedule = CASES.find((c) => c.id === "pipeline-schedule")!;
        const d = await schedule.open(page, s, "light");
        await settleAnimations(d);
        const trigger = d.getByRole("combobox").first();
        await trigger.click();
        const listbox = page.getByRole("listbox").first();
        await expect(listbox).toBeVisible();
        await settleAnimations(d);
        const t = (await trigger.boundingBox())!;
        const l = (await listbox.boundingBox())!;
        console.log(`[HEL-1774 popover] ${vp.width} ${JSON.stringify({ trigger: t, listbox: l })}`);
        const gap = Math.min(Math.abs(l.y - (t.y + t.height)), Math.abs(l.y + l.height - t.y));
        expect(gap, "listbox is adjacent to its trigger").toBeLessThanOrEqual(12);
        await expectUnderRateLimit(counter, `popover ${vp.width}`);
      });
    });
  }
}
