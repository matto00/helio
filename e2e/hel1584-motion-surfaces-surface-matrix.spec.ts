import { writeFileSync } from "node:fs";

import { expect, test, type APIRequestContext, type Page } from "@playwright/test";

import { waitForChartCanvas } from "./support/chartReady";
import { evidencePath } from "./support/evidencePath";
import { cells } from "./support/nightly";
import { clearLog, log, type Mode, type MotionRecord, type Theme } from "./support/motionRecorder";
import { cardEnters, start, TICKET } from "./support/hel1584-motion-surfaces";
import { waitForPanelGrid } from "./support/panelGridReady";

// HEL-1584 -- the motion pass on the product surfaces, in a REAL browser (jsdom reads every token as 0): the panel grid
// (cold-load entrance, drag lift and settle), the panel detail modal (backdrop, grow-from-card) and the command palette
// (entrance, results stagger), under Full, Subtle, Off and OS reduced motion with no saved choice, in the light theme
// (timing and movement; no colour or shadow is asserted).
//
// Every run records, from inside the page, each animation and transition the browser starts (motionRecorder.ts). Off
// and OS reduce must run nothing that moves for longer than 0.01ms; Subtle fades only; Full is the control that must
// animate (so each assertion can go red). The behavioural tests below it cover the rules about WHEN the grid enters
// (never on a warm switch, a Home round trip or an edit refetch), the width of the new crossfade layers, and the chart
// refresh morph.

test.describe.configure({ mode: "parallel" });
test.use({ viewport: { width: 1440, height: 900 } });

const INSTANT_MS = 0.01;

/** The surfaces this ticket animates. Other chrome (the rail, the body colour fade on first load) is outside it. */
const SURFACE_TARGET =
  /panel-grid|react-grid|ui-modal|command-palette|crossfade|mobile-panel-stack|save-state/;
const onSurface = (r: MotionRecord) => SURFACE_TARGET.test(r.target);
const slow = (r: MotionRecord) => r.duration > INSTANT_MS;

/** Sampled animation/transition properties of the open dialog and its backdrop, straight from the cascade. */
async function sampleDialog(page: Page, selector: string) {
  return page.locator(selector).evaluate((dialog) => {
    const own = getComputedStyle(dialog);
    const backdrop = getComputedStyle(dialog, "::backdrop");
    // The dialog's Web Animations (the expand-from), as the first keyframe each one starts from.
    const expandFrames = dialog
      .getAnimations()
      .filter((a) => !(a instanceof CSSAnimation) && !(a instanceof CSSTransition))
      .map((a) => String((a.effect as KeyframeEffect).getKeyframes()[0].transform));
    return {
      expandFrames,
      animationName: own.animationName,
      animationDuration: own.animationDuration,
      animationTimingFunction: own.animationTimingFunction,
      backdropName: backdrop.animationName,
      backdropDuration: backdrop.animationDuration,
    };
  });
}

const seconds = (value: string) => parseFloat(value) * (value.endsWith("ms") ? 1 : 1000);

async function driveSurfaces(page: Page, mode: Mode, theme: Theme, world: { dashboardId: string }) {
  const records: Record<string, MotionRecord[]> = {};
  const collect = async (key: string) => {
    records[key] = await log(page);
    await clearLog(page);
  };
  const shot = (name: string) =>
    page.screenshot({ path: evidencePath(TICKET, `${mode}-${theme}-${name}.png`) });

  // Cold load: the grid enters (Full), and the skeleton grid fades out in place.
  await page.mouse.move(5, 5);
  await page.goto(`/dashboards/${world.dashboardId}`);
  await page.waitForTimeout(250);
  await shot("1-grid-entrance-midflight");
  await waitForPanelGrid(page, 3);
  await waitForChartCanvas(page);
  await page.waitForTimeout(1500);
  await collect("load");

  // Drag: lift while held, settle on drop.
  await page.getByRole("button", { name: "Edit layout" }).click();
  await expect(page.locator(".panel-grid--editing")).toBeVisible();
  await page.waitForTimeout(600);
  const items = page.locator(".panel-grid > .react-grid-item");
  const item = items.filter({ hasText: "Metric" }).first();
  await item.scrollIntoViewIfNeeded();
  const card = item.locator(".panel-grid-card");
  const handle = item.locator(".panel-grid-card__handle");
  const box = (await handle.boundingBox())!;
  const hx = box.x + box.width / 2;
  const hy = box.y + box.height / 2;
  await page.mouse.move(hx, hy);
  await page.mouse.down();
  await page.mouse.move(hx + 30, hy + 8, { steps: 4 });
  await page.mouse.move(hx + 120, hy + 8, { steps: 6 });
  await page.waitForTimeout(450);
  const held = await card.evaluate((el) => {
    const transform = getComputedStyle(el).transform;
    return {
      scale: new DOMMatrix(transform === "none" ? undefined : transform).a,
      shadow: getComputedStyle(el).boxShadow,
      itemClass: el.parentElement!.className,
    };
  });
  await shot("2-grid-drag-lift");
  await clearLog(page);
  await page.mouse.up();
  await page.waitForTimeout(700);
  await collect("drag");
  await page.getByRole("button", { name: "Done" }).click();

  // Detail modal: click the card.
  await clearLog(page);
  await page
    .locator(".panel-grid-card", { hasText: "Table" })
    .first()
    .click({ position: { x: 20, y: 40 } });
  await expect(page.locator("dialog.panel-detail-modal[open]")).toBeVisible();
  const modalSample = await sampleDialog(page, "dialog.panel-detail-modal[open]");
  await page.waitForTimeout(80);
  await shot("3-modal-expanding");
  await page.waitForTimeout(500);
  await collect("modal");
  await page.keyboard.press("Escape");
  await expect(page.locator("dialog.panel-detail-modal[open]")).toHaveCount(0);

  // Command palette.
  await clearLog(page);
  await page.evaluate(() => {
    const w = window as unknown as { __gap: { worst: number; frames: number } };
    w.__gap = { worst: -1, frames: 0 };
    const started = performance.now();
    const tick = () => {
      document.querySelectorAll<HTMLElement>(".command-palette__group").forEach((group) => {
        const label = group.querySelector<HTMLElement>(".command-palette__group-label");
        const row = group.querySelector<HTMLElement>("li");
        if (!label || !row) return;
        const gap = Number(getComputedStyle(label).opacity) - Number(getComputedStyle(row).opacity);
        w.__gap.worst = Math.max(w.__gap.worst, gap);
        w.__gap.frames += 1;
      });
      if (performance.now() - started < 900) requestAnimationFrame(tick);
    };
    requestAnimationFrame(tick);
  });
  await page.keyboard.press("Control+k");
  await expect(page.locator("dialog.command-palette[open]")).toBeVisible();
  const paletteSample = await sampleDialog(page, "dialog.command-palette[open]");
  await page.waitForTimeout(100);
  await shot("4-palette-open");
  await page.waitForTimeout(600);
  await collect("palette");
  const gap = await page.evaluate(
    () => (window as unknown as { __gap: { worst: number; frames: number } }).__gap,
  );
  await page.keyboard.press("Escape");
  await expect(page.locator("dialog.command-palette[open]")).toHaveCount(0);

  if (mode === "full") {
    // Evidence frames: the same two entrances paused part-way, so a screenshot shows the middle of the motion (a live
    // screenshot lands after the 280ms entrance has finished).
    const freeze = (selector: string, at: number) =>
      page.evaluate(
        async ([sel, time]) => {
          const dialog = await new Promise<HTMLDialogElement>((resolve) => {
            const look = () => {
              const found = document.querySelector<HTMLDialogElement>(sel);
              if (found && found.getAnimations().length > 0) resolve(found);
              else requestAnimationFrame(look);
            };
            look();
          });
          dialog.getAnimations().forEach((a) => {
            a.pause();
            a.currentTime = Number(time);
          });
          document.getAnimations().forEach((a) => {
            const effect = a.effect as KeyframeEffect | null;
            if (effect && effect.pseudoElement === "::backdrop") {
              a.pause();
              a.currentTime = Number(time) / 2;
            }
          });
        },
        [selector, at] as const,
      );
    await page
      .locator(".panel-grid-card", { hasText: "Table" })
      .first()
      .click({ position: { x: 20, y: 40 } });
    await freeze("dialog.panel-detail-modal[open]", 110);
    await shot("5-modal-expand-mid-frame");
    await page.keyboard.press("Escape");
    await expect(page.locator("dialog.panel-detail-modal[open]")).toHaveCount(0);
    await page.keyboard.press("Control+k");
    await freeze("dialog.command-palette[open]", 90);
    await shot("6-palette-mid-frame");
    await page.keyboard.press("Escape");
  }
  return { records, held, modalSample, paletteSample, gap };
}

async function runMatrix(
  mode: Mode,
  theme: Theme,
  { page, request }: { page: Page; request: APIRequestContext },
) {
  test.setTimeout(180_000);
  const world = await start(page, request, mode, `${mode}-${theme}`, theme);
  const {
    records: r,
    held,
    modalSample,
    paletteSample,
    gap,
  } = await driveSurfaces(page, mode, theme, world);
  writeFileSync(
    evidencePath(TICKET, `motion-log-${mode}-${theme}.json`),
    JSON.stringify({ records: r, held, modalSample, paletteSample }, null, 2),
  );
  const all = Object.values(r).flat();

  if (mode === "full") {
    // Grid entrance: the three cards rise in reading order on the emphasized token, one stagger step apart.
    const enters = cardEnters(r.load);
    expect(enters.length, "card entrances recorded").toBeGreaterThanOrEqual(3);
    expect(enters.every((e) => e.moves && Math.abs(e.duration - 420) < 1)).toBe(true);
    expect([...new Set(enters.map((e) => Math.round(e.delay)))].sort((a, b) => a - b)).toEqual([
      0, 40, 80,
    ]);
    // Drag lift: scaled by the lift token and shadowed while held; the item itself has no animation class.
    expect(held.scale).toBeGreaterThan(1.005);
    expect(held.scale).toBeLessThan(1.02);
    expect(held.itemClass).toContain("react-draggable-dragging");
    expect(held.itemClass).not.toMatch(/motion-enter|motion-pop/);
    // Settle: the card's transform transitions back on the overshoot curve.
    const settle = r.drag.filter(
      (x) => x.target.includes("panel-grid-card") && x.name === "transform",
    );
    expect(settle.length, "card settle transition").toBeGreaterThanOrEqual(1);
    expect(settle.some((s) => Math.abs(s.duration - 280) < 1 && s.easing.includes("1.1"))).toBe(
      true,
    );
    // Modal: grows out of the card (one moving Web Animation on the dialog) and the backdrop fades over the quick token.
    const grow = r.modal.filter(
      (x) => x.kind === "waapi" && x.target.includes("ui-modal") && x.moves,
    );
    // One call in a production build; two under the dev server's StrictMode (the first is cancelled by the second).
    expect(grow.length, "expand-from animation").toBeGreaterThanOrEqual(1);
    expect(grow.length, "expand-from animation").toBeLessThanOrEqual(2);
    // Exactly one expansion, and it really starts from the card: scaled down and moved, not an identity (a repeat run of the
    // opening effect, as StrictMode does in dev, once measured the already-transformed dialog and replaced it with one).
    expect(modalSample.expandFrames).toHaveLength(1);
    const start = /translate\((-?[\d.]+)px, (-?[\d.]+)px\) scale\(([\d.]+)\)/.exec(
      modalSample.expandFrames[0],
    );
    expect(start, "a translate and scale start frame").not.toBeNull();
    const [, dx, dy, scale] = start!.map(Number);
    expect(scale, "starts scaled down to the card").toBeLessThan(0.9);
    expect(Math.abs(dx) + Math.abs(dy), "starts away from the dialog").toBeGreaterThan(20);
    expect(grow.every((g) => Math.abs(g.duration - 280) < 1)).toBe(true);
    expect(modalSample.animationName).toBe("ui-modal-fade-in");
    expect(modalSample.backdropName).toBe("ui-modal-backdrop-in");
    expect(seconds(modalSample.backdropDuration)).toBeCloseTo(160, 0);
    // Palette: drops in on the overshoot curve, backdrop fades, results stagger.
    expect(paletteSample.animationName).toBe("command-palette-in");
    expect(paletteSample.animationTimingFunction).toContain("1.1");
    expect(paletteSample.backdropName).toBe("ui-modal-backdrop-in");
    const rows = r.palette.filter((x) => x.name === "motion-enter");
    expect(rows.length, "result rows staggered").toBeGreaterThanOrEqual(4);
    expect(
      [...new Set(rows.map((x) => Math.round(x.delay)))].sort((a, b) => a - b).slice(0, 4),
    ).toEqual([0, 30, 60, 90]);
    // The step is the tight token and the cap bounds the whole list: the last row starts by about 210ms.
    expect(Math.max(...rows.map((x) => x.delay))).toBeLessThanOrEqual(215);
    // A group label is never more visible than its group's first row (no heading over rows that have not started).
    expect(gap.worst, "label opacity minus first-row opacity, worst frame").toBeLessThan(0.05);
    expect(gap.frames, "the sampler saw the entrance").toBeGreaterThan(5);
  } else if (mode === "subtle") {
    // Fades only: nothing that moves, no Web Animation, and the lift is a no-op.
    for (const key of Object.keys(r)) {
      const moving = r[key].filter((x) => onSurface(x) && x.moves && slow(x));
      expect(moving, `${mode}/${theme}/${key}: moving animations`).toEqual([]);
    }
    expect(all.filter((x) => x.kind === "waapi")).toEqual([]);
    expect(held.scale).toBe(1);
    const enters = cardEnters(r.load);
    expect(enters.length, "cards still fade in").toBeGreaterThanOrEqual(3);
    expect(enters.every((e) => !e.moves)).toBe(true);
    expect(modalSample.animationName).toBe("ui-modal-fade-in");
    expect(modalSample.backdropName).toBe("ui-modal-backdrop-in");
    expect(paletteSample.animationName).toBe("ui-modal-fade-in");
  } else {
    // Off and OS reduce with no saved choice: nothing that moves lasts longer than 0.01ms, no Web Animation.
    for (const key of Object.keys(r)) {
      const moving = r[key].filter((x) => onSurface(x) && x.moves && slow(x));
      expect(moving, `${mode}/${theme}/${key}: moving animations`).toEqual([]);
    }
    expect(all.filter((x) => x.kind === "waapi")).toEqual([]);
    expect(
      all.filter((x) => onSurface(x) && slow(x)),
      `${mode}/${theme}: surface animations longer than 0.01ms`,
    ).toEqual([]);
    expect(held.scale, "the lift token resolves to 1").toBe(1);
    expect(seconds(modalSample.backdropDuration)).toBeLessThan(0.1);
    expect(seconds(paletteSample.animationDuration)).toBeLessThan(0.1);
  }
}

for (const mode of ["full", "subtle", "off", "os-reduce"] as const) {
  // sweep: the other theme runs nightly
  for (const theme of cells(["light"], ["dark"])) {
    test(
      `HEL-1584 grid, modal and palette: ${mode} / ${theme}`,
      { tag: "@nightly" },
      async ({ page, request }) => {
        await runMatrix(mode, theme, { page, request });
      },
    );
  }
}
