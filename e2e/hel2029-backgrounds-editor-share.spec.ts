import { writeFileSync } from "node:fs";
import { expect, test } from "@playwright/test";
import { evidencePath } from "./support/evidencePath";
import {
  NONE,
  loginFor,
  openBoard,
  seedBoard,
  type Appearance,
} from "./support/hel2029-backgrounds";

// HEL-2029 -- the editor (kind picker -> save -> reload), the share view's own canvas, and the 500-row pinned-fill
// performance trace on a gradient dashboard (design.md D5: a long task over 50 ms switches the pinned fill to the opaque
// mean-colour fallback).

test.setTimeout(180_000);

const CSRF = { "X-Helio-Requested-With": "1" };

test("editor: gradient, texture and default round-trip through save and reload", async ({
  page,
  request,
}) => {
  await loginFor(page, request, "editor");
  const board = await seedBoard(request, NONE, "editor");
  await openBoard(page, "light", 1280, board.dashboardId);
  const shell = page.locator(".app-shell");
  await expect(shell).not.toHaveAttribute("data-dashboard-canvas", /.*/);

  const open = () => page.getByRole("button", { name: "Customize dashboard appearance" }).click();
  const save = async () => {
    await page.getByRole("button", { name: "Save dashboard style" }).click();
    await expect(page.getByRole("button", { name: "Save dashboard style" })).toHaveCount(0);
  };

  await open();
  await page.getByRole("radio", { name: "Gradient" }).click();
  await page.getByRole("button", { name: "Gradient preset: Lagoon" }).click();
  // Live preview before save.
  await expect(shell).toHaveAttribute("data-dashboard-canvas", "gradient");
  await page.screenshot({ path: evidencePath("HEL-2029", "editor-gradient-preview.png") });
  await save();
  await page.reload();
  await expect(shell).toHaveAttribute("data-dashboard-canvas", "gradient");
  await page.screenshot({ path: evidencePath("HEL-2029", "editor-gradient-saved.png") });

  await open();
  await expect(page.getByRole("radio", { name: "Gradient" })).toHaveAttribute(
    "aria-checked",
    "true",
  );
  await page.getByRole("radio", { name: "Texture" }).click();
  await page.getByRole("radio", { name: "Paper" }).click();
  await expect(page.getByRole("radio", { name: "Paper" })).toHaveAttribute("aria-checked", "true");
  // The swatches are painted by the dashboard's own texture tile (a non-empty image on the tile element).
  const tileImage = await page
    .locator('.dashboard-texture-swatch__tile[data-texture="paper"]')
    .evaluate((el) => getComputedStyle(el).backgroundImage);
  expect(tileImage).toContain("data:image/svg+xml");
  // ... and the rendered swatch shows texture: its pixels are not one flat colour.
  const swatchPng = (
    await page.locator('.dashboard-texture-swatch__tile[data-texture="paper"]').screenshot()
  ).toString("base64");
  const swatchSpread = await page.evaluate(async (b64) => {
    const img = new Image();
    img.src = `data:image/png;base64,${b64}`;
    await img.decode();
    const canvas = document.createElement("canvas");
    canvas.width = img.width;
    canvas.height = img.height;
    const ctx = canvas.getContext("2d")!;
    ctx.drawImage(img, 0, 0);
    // Inside the 1px border: a central band.
    const d = ctx.getImageData(6, 6, img.width - 12, img.height - 12).data;
    let lo = 255;
    let hi = 0;
    for (let i = 0; i < d.length; i += 4) {
      lo = Math.min(lo, d[i]);
      hi = Math.max(hi, d[i]);
    }
    return hi - lo;
  }, swatchPng);
  console.log(`HEL2029-SWATCH ${JSON.stringify({ swatchSpread })}`);
  expect(swatchSpread, "the paper swatch shows the tile's noise").toBeGreaterThanOrEqual(2);
  await page.screenshot({ path: evidencePath("HEL-2029", "editor-texture-swatches.png") });
  await save();
  await page.reload();
  await expect(shell).toHaveAttribute("data-dashboard-canvas", "texture");
  await expect(shell).toHaveAttribute("data-dashboard-texture", "paper");

  await open();
  await page.getByRole("radio", { name: "Default" }).click();
  await save();
  await page.reload();
  await expect(shell).not.toHaveAttribute("data-dashboard-canvas", /.*/);
  const list = await request.get("/api/dashboards");
  const stored = (
    (await list.json()) as { items: { id: string; appearance: Appearance }[] }
  ).items.find((d) => d.id === board.dashboardId);
  expect(stored?.appearance.canvas, "Default clears the canvas").toBeUndefined();
});

for (const width of [1280, 390]) {
  for (const [name, appearance, strong] of [
    [
      "gradient-strong",
      {
        background: "transparent",
        gridBackground: "transparent",
        canvas: { kind: "gradient", stops: ["#232a45", "#3a2a4a"], direction: "to-bottom" },
      },
      true,
    ],
    [
      "texture-grain",
      {
        background: "transparent",
        gridBackground: "transparent",
        canvas: { kind: "texture", texture: "grain" },
      },
      false,
    ],
  ] as const) {
    test(`share view ${name} at ${width}px paints the dashboard background on its own host`, async ({
      page,
      request,
      browser,
    }) => {
      await loginFor(page, request, `share-${name}-${width}`);
      const board = await seedBoard(request, appearance as Appearance, `share-${name}-${width}`);
      const share = await request.post(`/api/dashboards/${board.dashboardId}/share-tokens`, {
        data: {},
        headers: CSRF,
      });
      expect(share.status()).toBe(201);
      const { token } = (await share.json()) as { token: string };

      const context = await browser.newContext({ viewport: { width, height: 900 } });
      const viewer = await context.newPage();
      await viewer.addInitScript(() => window.localStorage.setItem("helio-theme", "light"));
      await viewer.goto(`/dashboards/${board.dashboardId}/panels?token=${token}`);
      const host = viewer.locator(".public-dashboard-canvas");
      await expect(host).toHaveAttribute(
        "data-dashboard-canvas",
        name.startsWith("gradient") ? "gradient" : "texture",
        { timeout: 30_000 },
      );
      if (strong) await expect(host).toHaveAttribute("data-dashboard-scrim", "");
      else await expect(host).not.toHaveAttribute("data-dashboard-scrim", /.*/);
      const paint = await host.evaluate((el) => getComputedStyle(el, "::before").backgroundImage);
      expect(paint, "the canvas pseudo-element paints the background").not.toBe("none");
      await viewer.waitForTimeout(800);
      await viewer.screenshot({ path: evidencePath("HEL-2029", `share-${name}-${width}.png`) });
      await context.close();
    });
  }
}

test("500-row pinned table on a gradient dashboard: scrolling stays under the 50 ms long-task line", async ({
  page,
  request,
}) => {
  await loginFor(page, request, "perf");
  const board = await seedBoard(
    request,
    {
      background: "transparent",
      gridBackground: "transparent",
      canvas: { kind: "gradient", stops: ["#9ca3af", "#a1a1aa"], direction: "to-bottom" },
    },
    "perf",
    500,
  );
  await openBoard(page, "light", 1280, board.dashboardId);
  await page.evaluate(() => {
    const w = window as unknown as { __long: number[] };
    w.__long = [];
    new PerformanceObserver((list) => {
      for (const e of list.getEntries()) w.__long.push(e.duration);
    }).observe({ entryTypes: ["longtask"] });
  });
  const scroller = page.locator(".ui-data-grid__scroll, .ui-data-grid").first();
  const scrolled = await scroller.evaluate(async (el) => {
    // The scrolling ancestor of the table: the first element from the grid up whose content overflows.
    let target: HTMLElement | null = el as HTMLElement;
    while (target && target.scrollHeight <= target.clientHeight + 1) target = target.parentElement;
    if (!target) return { moved: 0, rows: document.querySelectorAll("tbody tr").length };
    for (let y = 0; y <= target.scrollHeight; y += 120) {
      target.scrollTop = y;
      await new Promise((r) => requestAnimationFrame(() => r(null)));
    }
    return { moved: target.scrollTop, rows: document.querySelectorAll("tbody tr").length };
  });
  console.log(`HEL2029-PERF-SCROLL ${JSON.stringify(scrolled)}`);
  expect(scrolled.moved, "the table actually scrolled").toBeGreaterThan(500);
  // The grid windows its rows, so only a screenful is in the DOM at a time.
  expect(scrolled.rows, "rows rendered").toBeGreaterThan(5);
  await page.waitForTimeout(500);
  const long = await page.evaluate(() => (window as unknown as { __long: number[] }).__long);
  const max = Math.max(0, ...long);
  console.log(`HEL2029-PERF ${JSON.stringify({ longTasks: long.length, maxMs: max })}`);
  writeFileSync(
    evidencePath("HEL-2029", "perf-500-rows.json"),
    JSON.stringify({ rows: 500, longTasks: long, maxMs: max }, null, 2),
  );
  expect(max, "longest long task while scrolling a pinned table on a gradient").toBeLessThanOrEqual(
    50,
  );
});
