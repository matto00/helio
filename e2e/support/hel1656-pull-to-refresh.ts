import { expect, type APIRequestContext, type CDPSession, type Page } from "@playwright/test";

import { registerAndLogin } from "./auth";
import { evidencePath } from "./evidencePath";
import { isolateLivePage } from "./isolateLivePage";
import { post, seedWorld, setMotion } from "./motionPrimitivesSeed";

const AUTH = { prefix: "hel1656", displayName: "HEL-1656", domain: "example.com" } as const;
export const ROWS = /\/api\/outputs\/[^/]+\/rows/;

export async function shot(page: Page, name: string) {
  await page.screenshot({ path: evidencePath("HEL-1656", `${name}.png`) });
}

export async function openDashboard(
  page: Page,
  request: APIRequestContext,
  width: number,
  height: number,
  label: string,
  options: { motion?: "full" | "subtle" | "off"; theme?: "light" | "dark" } = {},
) {
  await page.setViewportSize({ width, height });
  await page.addInitScript(
    (t) => window.localStorage.setItem("helio-theme", t),
    options.theme ?? "light",
  );
  await registerAndLogin(page, request, { ...AUTH, label });
  await isolateLivePage(page);
  if (options.motion) await setMotion(page.request, options.motion);
  const world = await seedWorld(page.request, `P${label}`);
  // A text panel (no output: a pull must not touch it) and enough long markdown that the page scrolls.
  for (let n = 1; n <= 4; n += 1) {
    await post(page.request, "/api/panels", {
      dashboardId: world.dashboardId,
      title: `Notes ${n}`,
      type: "markdown",
      config: {
        content: Array.from({ length: 8 }, () => "Lorem ipsum dolor sit amet.").join("\n\n"),
      },
    });
  }
  const seen = countRows(page);
  await page.goto(`/dashboards/${world.dashboardId}`);
  await expect(page.locator(".mobile-panel-stack")).toHaveCount(1);
  await expect(page.locator(".mobile-panel-stack__item--output")).toHaveCount(3);
  await page.evaluate(() => document.fonts.ready.then(() => undefined));
  // The initial loads: every output panel fetched its rows and none is still spinning.
  await expect.poll(() => seen.urls.length).toBeGreaterThanOrEqual(3);
  await expect(page.locator(".mobile-panel-stack__item--output .ui-spinner")).toHaveCount(0);
  return { ...world, seen };
}

export async function client(page: Page): Promise<CDPSession> {
  return page.context().newCDPSession(page);
}

export async function touch(
  cdp: CDPSession,
  type: "touchStart" | "touchMove" | "touchEnd",
  x: number,
  y: number,
) {
  await cdp.send("Input.dispatchTouchEvent", {
    type,
    touchPoints: type === "touchEnd" ? [] : [{ x, y }],
  });
}

/** Press at (x, y) and drag `distance` px down in small steps, leaving the finger down. */
export async function dragDown(cdp: CDPSession, x: number, y: number, distance: number) {
  await touch(cdp, "touchStart", x, y);
  const steps = Math.ceil(distance / 10);
  for (let i = 1; i <= steps; i += 1) {
    await touch(cdp, "touchMove", x, y + Math.min(distance, i * 10));
  }
}

/** A point on the first output card, below the page chrome, to start touches on. */
export async function cardPoint(page: Page) {
  const card = page.locator(".mobile-panel-stack__item").first();
  await expect(card).toBeVisible();
  let box: { x: number; y: number; width: number } | null = null;
  await expect
    .poll(async () => {
      box = await card.boundingBox();
      return box !== null;
    })
    .toBe(true);
  const { x, y, width } = box!;
  return { x: x + width / 2, y: y + 24 };
}

function countRows(page: Page) {
  const urls: string[] = [];
  const runs: string[] = [];
  page.on("request", (req) => {
    if (ROWS.test(req.url()) && req.method() === "GET") urls.push(req.url());
    if (/\/runs\b/.test(req.url()) && req.method() === "POST") runs.push(req.url());
  });
  return { urls, runs };
}
