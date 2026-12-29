import { expect, test, type Page } from "@playwright/test";
import { registerAndLogin } from "./support/auth";
import { cells } from "./support/nightly";

// HEL-1749 -- Home's opening-line loading placeholder shows one skeleton bar per rendered line of the hidden default
// sentence (it was one bar centred over two lines at 431-604px in Sans). The placeholder is held in its loading
// state by never fulfilling /api/home-summary, so ONE page is resized through the widths and switched between type
// styles (HEL-2299; it used to be a page load per width and theme). Geometry is read from a screenshot (mechanism
// independent), not from the CSS: bar thickness 0.8em +/-1px, gap between bars >= 8px (--space-2), rounded corners.
// Only the flat fill compares a colour, so only that runs in both themes.

test.describe.configure({ mode: "parallel" });
test.setTimeout(120_000);

const BAR = ".home-opening__ghost .home-opening__ghost-bar";
const WIDTHS = [320, 375, 430, 431, 480, 540, 604, 605, 1024, 1280] as const;
const GEOMETRY_WIDTHS = [320, 375, 430, 431, 480, 500, 604] as const;
/** The bar vs the page background differ by about 7/255 in the flat fill, in both themes. */
const PIXEL_THRESHOLD = 2;

interface Frag {
  x: number;
  y: number;
  w: number;
  h: number;
}
interface Probe {
  fontSize: number;
  lineHeight: number;
  ghostHeight: number;
  ghostTop: number;
  frags: Frag[];
}

async function openPlaceholder(
  page: Page,
  request: Parameters<typeof registerAndLogin>[1],
  theme: "light" | "dark",
  width: number,
  label: string,
) {
  await page.setViewportSize({ width, height: 900 });
  await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
  await registerAndLogin(page, request, {
    prefix: "hel1749",
    displayName: "HEL-1749",
    domain: "example.com",
    label,
    isolate: true,
  });
  await page.route("**/api/home-summary**", () => {});
  await page.goto("/home", { waitUntil: "load" });
  await settle(page, width);
}

/** Waits until the window is `width` wide, fonts are ready and the placeholder's box and bar fragments have stayed the
 *  same for ten frames (a resize across a shell breakpoint remounts the placeholder). */
async function settle(page: Page, width: number): Promise<void> {
  await page.waitForFunction((w) => window.innerWidth === w, width);
  await page.waitForSelector(".home-opening__ghost", { state: "attached" });
  await page.evaluate(async (barSel) => {
    await document.fonts.ready;
    const read = () =>
      JSON.stringify([
        document.querySelector(".home-opening__ghost")?.getBoundingClientRect(),
        [...(document.querySelector(barSel)?.getClientRects() ?? [])],
      ]);
    let last = read();
    let same = 0;
    while (same < 10) {
      await new Promise((resolve) => requestAnimationFrame(resolve));
      const next = read();
      same = next === last ? same + 1 : 0;
      last = next;
    }
  }, BAR);
}

async function resize(page: Page, width: number): Promise<void> {
  await page.setViewportSize({ width, height: 900 });
  await settle(page, width);
}

async function probe(page: Page): Promise<Probe> {
  return page.evaluate((barSel) => {
    const ghost = document.querySelector(".home-opening__ghost") as HTMLElement;
    const bar = document.querySelector(barSel);
    const cs = getComputedStyle(ghost);
    const rect = ghost.getBoundingClientRect();
    return {
      fontSize: parseFloat(cs.fontSize),
      lineHeight: parseFloat(cs.lineHeight),
      ghostHeight: rect.height,
      ghostTop: rect.top,
      frags: bar
        ? [...bar.getClientRects()].map((r) => ({ x: r.x, y: r.y, w: r.width, h: r.height }))
        : [],
    };
  }, BAR);
}

function lineCount(p: Probe): number {
  return Math.round(p.ghostHeight / p.lineHeight);
}

/** Decodes a PNG in a scratch page of the same context and returns a pixel reader's results. */
async function scanShot(
  page: Page,
  png: Buffer,
  columns: number[],
  bg: [number, number, number] | null,
  extra: Array<[number, number]>,
): Promise<{ bg: number[]; runs: Array<Array<[number, number]>>; pixels: number[][] }> {
  const helper = await page.context().newPage();
  try {
    return await helper.evaluate(
      async ({ b64, columns, bg, extra, threshold }) => {
        const img = new Image();
        img.src = `data:image/png;base64,${b64}`;
        await img.decode();
        const canvas = document.createElement("canvas");
        canvas.width = img.width;
        canvas.height = img.height;
        const g = canvas.getContext("2d")!;
        g.drawImage(img, 0, 0);
        const px = (x: number, y: number) =>
          [...g.getImageData(Math.round(x), Math.round(y), 1, 1).data].slice(0, 3);
        const back = bg ?? px(1, 1);
        const differs = (c: number[]) =>
          Math.max(...c.map((v, i) => Math.abs(v - back[i]))) >= threshold;
        const runs = columns.map((x) => {
          const col = g.getImageData(Math.round(x), 0, 1, img.height).data;
          const out: Array<[number, number]> = [];
          let start = -1;
          for (let y = 0; y <= img.height; y++) {
            const on = y < img.height && differs([col[y * 4], col[y * 4 + 1], col[y * 4 + 2]]);
            if (on && start < 0) start = y;
            if (!on && start >= 0) {
              out.push([start, y - 1]);
              start = -1;
            }
          }
          return out;
        });
        return {
          bg: back,
          runs,
          pixels: extra.map(([x, y]) => px(x, y)),
        };
      },
      { b64: png.toString("base64"), columns, bg, extra, threshold: PIXEL_THRESHOLD },
    );
  } finally {
    await helper.close();
  }
}

/** Per fragment: the painted bar's [top, bottom] in page y (the Home page's dot grid adds 1-2px specks, so a
 *  bar is a run of at least 8px; several columns are scanned and the thinnest run taken, so a speck touching
 *  the bar can only widen one column). Also the corner pixels for the rounding check. */
async function paintedBars(page: Page, p: Probe, width: number) {
  const top = Math.max(0, Math.floor(p.ghostTop) - 12);
  const height = Math.ceil(p.ghostHeight) + 24;
  const png = await page.screenshot({ clip: { x: 0, y: top, width, height } });
  const bars: Array<{
    top: number;
    bottom: number;
    thickness: number;
    cornerOutside: number[];
    edge: number[];
  }> = [];
  for (const frag of p.frags) {
    const columns = [0.3, 0.4, 0.5, 0.6, 0.7].map((f) => frag.x + frag.w * f);
    const lo = frag.y - top - 0.5;
    const hi = frag.y + frag.h - top + 0.5;
    const first = await scanShot(page, png, columns, null, []);
    const perColumn = first.runs.map((runs) =>
      runs.filter(([a, b]) => b - a + 1 >= 8 && a >= lo && b <= hi),
    );
    expect(
      perColumn.every((runs) => runs.length === 1),
      `one painted bar per fragment per column, got ${JSON.stringify(perColumn)}`,
    ).toBe(true);
    const thinnest = perColumn
      .map((runs) => runs[0])
      .sort((a, b) => a[1] - a[0] - (b[1] - b[0]))[0];
    const [barTop, barBottom] = thinnest;
    const corners = await scanShot(page, png, [], first.bg as [number, number, number], [
      [frag.x + 1, barTop + 1],
      [frag.x + 8, barTop + 1],
    ]);
    const differs = (c: number[]) =>
      Math.max(...c.map((v, i) => Math.abs(v - first.bg[i]))) >= PIXEL_THRESHOLD;
    bars.push({
      top: barTop + top,
      bottom: barBottom + top,
      thickness: barBottom - barTop + 1,
      cornerOutside: differs(corners.pixels[0]) ? [1] : [],
      edge: differs(corners.pixels[1]) ? [1] : [],
    });
  }
  return bars;
}

async function expectBarLook(page: Page, width: number) {
  const p = await probe(page);
  expect(p.frags.length, "the placeholder has bar fragments").toBeGreaterThan(0);
  const bars = await paintedBars(page, p, width);
  expect(bars.length).toBe(p.frags.length);
  for (const bar of bars) {
    expect(
      Math.abs(bar.thickness - 0.8 * p.fontSize),
      `thickness ${bar.thickness} at ${width}px`,
    ).toBeLessThanOrEqual(1);
    // Rounded ends: the very corner is page background, a few px along the top edge is bar.
    expect(bar.cornerOutside, "top-left corner pixel is the page, not the bar").toEqual([]);
    expect(bar.edge, "top edge, 8px in, is bar").toEqual([1]);
  }
  for (let i = 1; i < bars.length; i++) {
    expect(
      bars[i].top - bars[i - 1].bottom - 1,
      "gap between consecutive bars",
    ).toBeGreaterThanOrEqual(8);
  }
  return { p, bars };
}

/** The bar's classes and hiding: one fragment per line, one skeleton, masked, shimmering, hidden from assistive tech. */
async function expectFragmentPerLine(page: Page, width: number) {
  const p = await probe(page);
  expect(p.frags.length, `bar fragments at ${width}px`).toBe(lineCount(p));
  for (const f of p.frags) expect(f.w).toBeGreaterThan(0);
  // The default sentence ("All quiet: nothing failed or needs you.") is one line in Sans from 431px up.
  if (width >= 431) expect(p.frags.length, `one line at ${width}px`).toBe(1);

  const style = await page.evaluate((barSel) => {
    const bar = document.querySelector(barSel) as HTMLElement;
    const cs = getComputedStyle(bar);
    const skeletons = document.querySelectorAll(".home-opening__loading .ui-skeleton");
    return {
      visibility: cs.visibility,
      color: cs.color,
      display: cs.display,
      clone: cs.getPropertyValue("box-decoration-break"),
      wclone: cs.getPropertyValue("-webkit-box-decoration-break"),
      backgroundImage: cs.backgroundImage,
      animationName: cs.animationName,
      maskImage: cs.maskImage,
      skeletons: skeletons.length,
      skeletonIsBar: skeletons[0] === bar,
      ghostHidden: getComputedStyle(bar.parentElement!).visibility,
      ghostAria: bar.parentElement!.getAttribute("aria-hidden"),
    };
  }, BAR);
  expect(style.visibility).toBe("visible");
  expect(style.color).toBe("rgba(0, 0, 0, 0)");
  expect(style.display).toBe("inline");
  expect(style.clone).toBe("clone");
  expect(style.wclone).toBe("clone");
  expect(style.backgroundImage).toContain("linear-gradient");
  expect(style.animationName).toBe("ui-skeleton-shimmer");
  expect(style.maskImage).not.toBe("none");
  expect(style.skeletons, "exactly one skeleton under the placeholder").toBe(1);
  expect(style.skeletonIsBar).toBe(true);
  expect(style.ghostHidden).toBe("hidden");
  expect(style.ghostAria).toBe("true");
}

/** The reduced-motion flat fill at 500px in Mono: no shimmer, the soft surface colour, still one bar per line. */
async function expectFlatFill(page: Page) {
  // Let the page's colour transitions settle: the fill changes from the gradient (no colour) to the flat one.
  await page.waitForTimeout(800);
  const style = await page.evaluate(
    ([barSel]) => {
      const bar = document.querySelector(barSel) as HTMLElement;
      const cs = getComputedStyle(bar);
      const probeEl = document.createElement("div");
      probeEl.style.background = "var(--app-surface-soft)";
      document.body.append(probeEl);
      const soft = getComputedStyle(probeEl).backgroundColor;
      probeEl.remove();
      return {
        animationName: cs.animationName,
        image: cs.backgroundImage,
        color: cs.backgroundColor,
        soft,
      };
    },
    [BAR],
  );
  expect(style.animationName).toBe("none");
  expect(style.image).toBe("none");
  expect(style.color).toBe(style.soft);
  const { p } = await expectBarLook(page, 500);
  expect(p.frags.length, "one bar per line, and the sentence wraps").toBe(lineCount(p));
  expect(p.frags.length).toBeGreaterThanOrEqual(2);
}

/** The two geometry tests run light on pull requests and dark nightly (HEL-2306). */
const [GEOMETRY_THEME] = cells<"light" | "dark">(["light"], ["dark"]);

test(
  "HEL-1749 one painted bar fragment per line of the hidden sentence, at every width",
  { tag: ["@layout", "@nightly"] },
  async ({ page, request }) => {
    await openPlaceholder(page, request, GEOMETRY_THEME, WIDTHS[0], "fragments");
    // sweep: one page resized across the wrap points, which is what this test is about
    for (const width of WIDTHS) {
      await resize(page, width);
      await expectFragmentPerLine(page, width);
    }
  },
);

test(
  "HEL-1749 bars are 0.8em thick, >= 8px apart, with rounded ends, at every width and type style",
  { tag: ["@layout", "@nightly"] },
  async ({ page, request }) => {
    // A flat fill (reduced motion): in the light theme the shimmer gradient passes through the page background's
    // own colour (soft < page < raised), which a pixel scan cannot tell from "no bar". Geometry does not depend on it.
    await page.emulateMedia({ reducedMotion: "reduce" });
    await openPlaceholder(page, request, GEOMETRY_THEME, GEOMETRY_WIDTHS[0], "geometry");
    // sweep: one page resized through the widths where the bar can wrap
    for (const width of GEOMETRY_WIDTHS) {
      await resize(page, width);
      await expectBarLook(page, width);
    }
    await resize(page, 1280);
    const { p } = await expectBarLook(page, 1280);
    expect(p.frags.length, "one bar spans the one-line sentence").toBe(1);

    for (const style of ["serif", "mono"] as const) {
      await page.evaluate((s) => {
        document.documentElement.dataset.typeStyle = s;
      }, style);
      await settle(page, 1280);
      const styled = await probe(page);
      expect(styled.frags.length, `${style}: one fragment per line`).toBe(lineCount(styled));
      await expectBarLook(page, 1280);
    }
  },
);

// sweep: the flat fill is a theme colour, so both themes
for (const theme of ["light", "dark"] as const) {
  test(
    `HEL-1749 ${theme} reduced motion (os and off): flat fill, still one bar per line`,
    { tag: "@colour" },
    async ({ page, request }) => {
      await page.emulateMedia({ reducedMotion: "reduce" });
      await openPlaceholder(page, request, theme, 500, `rm${theme}`);
      // The shorter default sentence no longer wraps in Sans at 500px, so Mono (a wider face) supplies the two lines
      // this test is about.
      await page.evaluate(() => {
        document.documentElement.dataset.typeStyle = "mono";
      });
      await test.step("OS reduced motion", () => expectFlatFill(page));
      // The OS setting off again, so the app's own "off" is what makes the second check flat.
      await page.emulateMedia({ reducedMotion: "no-preference" });
      await expect(page.locator(BAR)).toHaveCSS("animation-name", "ui-skeleton-shimmer");
      await page.evaluate(() => {
        document.documentElement.dataset.motion = "off";
      });
      await test.step("app motion off", () => expectFlatFill(page));
    },
  );
}
