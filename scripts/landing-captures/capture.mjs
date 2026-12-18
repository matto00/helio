// Captures each example dashboard (light and dark, 1440x720 at 2x), measures the panel rectangles, and cuts the OG
// image from the launch capture. Runs inside run.mjs with a logged-in Playwright context; refuses to save a page that
// is not the expected dashboard.
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";

import { APP_BASE_URL, OG_FILE, RECTS_FILE, SHOTS_DIR } from "./lib/config.mjs";
import { sleep } from "./lib/api.mjs";
import {
  PACE_MS,
  VIEWPORT,
  assertDashboard,
  assertResting,
  dismissBanner,
  newPage,
} from "./lib/shell.mjs";

// News photos belong to their publishers: blurred in the capture, and the page credits the sources.
const BLUR_CSS = ".image-panel img, .image-panel__img { filter: blur(26px) saturate(.8); }";

export const CASES = [
  ["launch", "Launch week"],
  ["revenue", "Revenue"],
  ["oss", "Open source"],
  ["fantasy", "Fantasy league"],
  ["news", "News Overview"],
  ["helio", "Building Helio"],
];

async function measure(page) {
  const rects = await page.$$eval(".panel-grid-card", (els) =>
    els.map((e) => {
      const r = e.getBoundingClientRect();
      return [Math.round(r.x), Math.round(r.y), Math.round(r.width), Math.round(r.height)];
    }),
  );
  return rects.sort((a, b) => a[1] - b[1] || a[0] - b[0]);
}

/** Measured keys are `<case>/<theme>`: every capture is measured from the DOM of the page that is then screenshotted. */
export async function captureAll(browser, sessionCookie, ids) {
  mkdirSync(SHOTS_DIR, { recursive: true });
  const ordered = CASES.map(([key, name]) => [ids[key], name]);
  const measured = {};
  for (const theme of ["light", "dark"]) {
    const { ctx, page } = await newPage(browser, sessionCookie, theme);
    for (const [i, [key, name]] of CASES.entries()) {
      const label = `${key}/${theme}`;
      await page.goto(`${APP_BASE_URL}/dashboards/${ids[key]}`);
      await assertDashboard(page, ids[key], name, label, ordered);
      await sleep(3000);
      if (key === "news") {
        await page.addStyleTag({ content: BLUR_CSS });
        const loaded = await page.$$eval(
          ".image-panel img",
          (imgs) => imgs.length > 0 && imgs.every((img) => img.complete && img.naturalWidth > 0),
        );
        if (!loaded) throw new Error(`${label}: the news photo did not load; refusing to save it`);
        await sleep(300);
      }
      await dismissBanner(page, label);
      // The Dismiss button sits where the top-right panel lands once the banner is gone, so the click leaves that
      // panel hovered. Park the pointer off the board, let the action row's fade-out finish, and prove it is gone.
      await page.mouse.move(VIEWPORT.width - 10, VIEWPORT.height - 20);
      await sleep(1500);
      await assertResting(page, label);
      measured[label] = await measure(page);
      console.log(`  measured ${label}: ${JSON.stringify(measured[label])}`);
      await page.screenshot({
        path: resolve(SHOTS_DIR, `uc-${key}-${theme}.jpg`),
        type: "jpeg",
        quality: 82,
      });
      console.log(`  captured ${label}`);
      if (!(theme === "dark" && i === CASES.length - 1)) await sleep(PACE_MS);
    }
    await ctx.close();
  }
  return measured;
}

/**
 * All twelve captures share one layout: each must hold exactly four rectangles, wholly inside the viewport, and all
 * twelve must agree within 1px. Counts are checked for every capture before any comparison.
 */
export function writeRects(measured) {
  const entries = Object.entries(measured);
  if (entries.length !== CASES.length * 2)
    throw new Error(`expected ${CASES.length * 2} measured captures, got ${entries.length}`);
  for (const [label, rects] of entries) {
    if (rects.length !== 4)
      throw new Error(`${label}: expected 4 panel rectangles, measured ${rects.length}`);
    for (const [x, y, w, h] of rects) {
      if (x < 0 || y < 0 || x + w > VIEWPORT.width || y + h > VIEWPORT.height)
        throw new Error(
          `${label}: rectangle ${[x, y, w, h]} is not inside ${VIEWPORT.width}x${VIEWPORT.height}`,
        );
    }
  }
  const [[firstLabel, first], ...rest] = entries;
  for (const [label, other] of rest) {
    const same = other.every((r, i) => r.every((v, j) => Math.abs(v - first[i][j]) <= 1));
    if (!same)
      throw new Error(
        `panel rectangles differ between ${firstLabel} and ${label}: ${JSON.stringify(first)} vs ${JSON.stringify(other)}`,
      );
  }
  // Written in Prettier's own layout so the committed file passes `format:check` untouched.
  const rows = first.map((r) => `    [${r.join(", ")}]`).join(",\n");
  const body = `{\n  "width": ${VIEWPORT.width},\n  "height": ${VIEWPORT.height},\n  "panels": [\n${rows}\n  ]\n}\n`;
  writeFileSync(RECTS_FILE, body);
  return first;
}

/** 1200x630 centre crop of the launch capture, rendered by Playwright (no image dependency). */
export async function writeOgImage(browser) {
  const shot = readFileSync(resolve(SHOTS_DIR, "uc-launch-light.jpg")).toString("base64");
  const page = await browser.newPage({
    viewport: { width: 1200, height: 630 },
    deviceScaleFactor: 1,
  });
  await page.setContent(
    `<body style="margin:0;overflow:hidden"><img style="height:630px;width:auto;position:absolute;left:50%;transform:translateX(-50%)" src="data:image/jpeg;base64,${shot}"></body>`,
  );
  mkdirSync(dirname(OG_FILE), { recursive: true });
  await page.screenshot({ path: OG_FILE, type: "jpeg", quality: 85 });
  await page.close();
}
