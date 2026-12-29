import { writeFileSync } from "node:fs";
import { expect, test, type Locator, type Page } from "@playwright/test";
import { CONTRACT_RATIO } from "../frontend/src/theme/contrastFloor";
import { evidencePath } from "./support/evidencePath";
import { uploadSolidImage } from "./support/hel2083-image";
import { NIGHTLY } from "./support/nightly";
import {
  MAX_DELTA,
  NONE,
  THEME_BASE,
  contrast,
  loginFor,
  meanColor,
  openBoard,
  parseCssColor,
  seedBoard,
  type Rgb,
} from "./support/hel2029-backgrounds";
import { patchIn, pinFirstColumn, scrollTable, tableCard } from "./support/hel2029-pinned";

// HEL-2083 D5 -- the rest of the image readability measurements, from rendered pixels, over a black and a white image in
// both themes: the pinned table cell beside the scrimmed card (the recorded band), the phone's refresh line and chip row
// plates, the share view's empty state plate, and that an in-panel empty state gets no plate.

test.setTimeout(120_000);

const CSRF = { "X-Helio-Requested-With": "1" };
const IMAGES: Record<string, Rgb> = { black: [4, 4, 4], white: [251, 251, 251] };
const THEMES = ["light", "dark"] as const;

async function post<T>(page: Page, path: string, data: unknown): Promise<T> {
  const res = await page.request.post(path, { data, headers: CSRF });
  expect(res.status(), await res.text()).toBeLessThan(300);
  return (await res.json()) as T;
}

async function imageCanvas(page: Page, color: Rgb) {
  const uploadId = await uploadSolidImage(page.request, color);
  return { kind: "image", uploadId, fit: "cover" };
}

async function patchCanvas(page: Page, dashboardId: string, canvas: unknown) {
  const res = await page.request.patch(`/api/dashboards/${dashboardId}`, {
    data: { appearance: { ...NONE, canvas } },
    headers: CSRF,
  });
  expect(res.status(), await res.text()).toBe(200);
}

/** The element is an opaque `--app-bg` plate and its text (the first text-bearing descendant, else itself) meets 4.5:1. */
async function expectPlate(page: Page, el: Locator, theme: "light" | "dark", name: string) {
  await expect(el, name).toBeVisible();
  const info = await el.evaluate((node) => {
    const own = getComputedStyle(node);
    const text =
      node.querySelector(
        ".ui-empty-state__title, .dashboard-refresh-line__text, button, a, span",
      ) ?? node;
    const textStyle = getComputedStyle(text);
    return {
      background: own.backgroundColor,
      color: textStyle.color,
      // A chip paints its own opaque surface under its text; every other text sits straight on the plate.
      textBackground: /rgba\(.*, 0\)$/.test(textStyle.backgroundColor)
        ? ""
        : textStyle.backgroundColor,
    };
  });
  const plate = parseCssColor(info.background);
  expect(MAX_DELTA(plate, THEME_BASE[theme]), `${name} plate colour`).toBeLessThanOrEqual(2);
  expect(
    contrast(
      parseCssColor(info.color),
      info.textBackground === "" ? plate : parseCssColor(info.textBackground),
    ),
    `${name} text on its plate`,
  ).toBeGreaterThanOrEqual(CONTRACT_RATIO);
  const box = await el.boundingBox();
  expect(box, name).not.toBeNull();
  const under = await meanColor(page, {
    x: box!.x + 1,
    y: box!.y + box!.height / 2 - 2,
    width: 4,
    height: 4,
  });
  expect(MAX_DELTA(under, THEME_BASE[theme]), `${name} pixel under the plate`).toBeLessThanOrEqual(
    4,
  );
}

for (const [imageName, pixel] of Object.entries(IMAGES)) {
  for (const theme of THEMES) {
    for (const width of [1280, 390]) {
      test(`pinned cell band${width === 390 ? " and phone plates" : ""}: ${imageName} image, ${theme}, ${width}px`, async ({
        page,
        request,
      }) => {
        await loginFor(page, request, `image-pin-${imageName}-${theme}-${width}`);
        const board = await seedBoard(request, NONE, `image-pin-${imageName}`, 40);
        await patchCanvas(page, board.dashboardId, await imageCanvas(page, pixel));
        await openBoard(page, theme, width, board.dashboardId);
        await expect(page.locator(".app-shell")).toHaveAttribute("data-dashboard-canvas", "image");

        const card = tableCard(page);
        await card.scrollIntoViewIfNeeded();
        await pinFirstColumn(page);
        await scrollTable(page, "y", 100000);
        const pinned = card.locator("tbody td.ui-data-grid__pinned-cell").last();
        const beside = pinned.locator("xpath=..").locator("td").nth(1);
        await pinned.scrollIntoViewIfNeeded();
        const pb = (await pinned.boundingBox())!;
        const nb = (await beside.boundingBox())!;
        const pinnedPatch = await patchIn(page, pb, pb.width - 14);
        const besidePatch = await patchIn(page, nb, 4);
        const delta = MAX_DELTA(pinnedPatch, besidePatch);
        // The pinned fill drops the image's contribution (`--app-bg`); the card beside it is `0.82 * app-bg + 0.18 * pixel`,
        // so the band is exactly the scrim's 18% of the distance between the theme base and the pixel.
        const expectedBand =
          Math.max(...THEME_BASE[theme].map((v, i) => Math.abs(v - pixel[i]))) * 0.18;
        const result = { imageName, theme, width, pinnedPatch, besidePatch, delta, expectedBand };
        console.log(`HEL2083-PINNED ${JSON.stringify(result)}`);
        writeFileSync(
          evidencePath("HEL-2083", `pinned-${imageName}-${theme}-${width}.json`),
          JSON.stringify(result, null, 2),
        );
        expect(
          MAX_DELTA(pinnedPatch, THEME_BASE[theme]),
          "pinned cell is the theme background",
        ).toBeLessThanOrEqual(3);
        expect(
          Math.abs(delta - expectedBand),
          "band is the scrim's transparency",
        ).toBeLessThanOrEqual(4);

        if (width === 390) {
          await page.locator(".dashboard-refresh-line").first().scrollIntoViewIfNeeded();
          await page.screenshot({
            path: evidencePath("HEL-2083", `phone-plates-${imageName}-${theme}-390.png`),
          });
          await expectPlate(
            page,
            page.locator(".dashboard-refresh-line").first(),
            theme,
            "refresh line",
          );
          await expectPlate(page, page.locator(".dashboard-chip-row").first(), theme, "chip row");
        }
      });

      // The share view at 390 px keeps black in light and white in dark on pull requests (HEL-2299), and the nightly run
      // holds the other two; this is the loop's last test.
      if ((width !== 390 || imageName === (theme === "light" ? "black" : "white")) === NIGHTLY)
        continue;

      test(
        `share view empty state plate: ${imageName} image, ${theme}, ${width}px`,
        {
          tag: "@nightly",
        },
        async ({ page, request, browser }) => {
          await loginFor(page, request, `image-share-${imageName}-${theme}-${width}`);
          const dash = await post<{ id: string }>(page, "/api/dashboards", {
            name: "hel2083 empty share",
          });
          await patchCanvas(page, dash.id, await imageCanvas(page, pixel));
          const { token } = await post<{ token: string }>(
            page,
            `/api/dashboards/${dash.id}/share-tokens`,
            {},
          );
          const context = await browser.newContext({
            viewport: { width, height: width < 600 ? 844 : 900 },
          });
          const viewer = await context.newPage();
          await viewer.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
          await viewer.goto(`/dashboards/${dash.id}/panels?token=${token}`);
          const host = viewer.locator(".public-dashboard-canvas");
          await expect(host).toHaveAttribute("data-dashboard-canvas", "image", { timeout: 30_000 });
          await viewer.waitForTimeout(600);
          await expectPlate(
            viewer,
            host.locator(".ui-empty-state").first(),
            theme,
            "share empty state",
          );
          await viewer.screenshot({
            path: evidencePath("HEL-2083", `share-empty-${imageName}-${theme}-${width}.png`),
          });
          await context.close();
        },
      );
    }
  }
}

test("an in-panel empty state on an image dashboard gets no plate", async ({ page, request }) => {
  await loginFor(page, request, "image-inpanel");
  const board = await seedBoard(request, NONE, "image-inpanel");
  await patchCanvas(page, board.dashboardId, await imageCanvas(page, IMAGES.white));
  // A group whose only member panel was deleted renders `GroupRenderer`'s "This group is empty" inside its card.
  const members: string[] = [];
  for (const title of ["hel2083 member a", "hel2083 member b"]) {
    const m = await post<{ id: string }>(page, "/api/panels", {
      dashboardId: board.dashboardId,
      title,
      type: "markdown",
      config: { content: "member" },
    });
    members.push(m.id);
  }
  await post(page, "/api/panels", {
    dashboardId: board.dashboardId,
    title: "hel2083 group",
    type: "group",
    config: { members: members.map((panelId) => ({ panelId })), arrangement: "auto" },
  });
  for (const id of members) {
    const del = await request.delete(`/api/panels/${id}`, { headers: CSRF });
    expect(del.status(), await del.text()).toBeLessThan(300);
  }
  await page.setViewportSize({ width: 1280, height: 900 });
  await page.addInitScript(() => window.localStorage.setItem("helio-theme", "light"));
  await page.goto(`/dashboards/${board.dashboardId}`);
  const inPanel = page
    .locator(".panel-grid-card .ui-empty-state", { hasText: "This group is empty" })
    .first();
  await expect(inPanel).toBeVisible({ timeout: 30_000 });
  const style = await inPanel.evaluate((el) => {
    const s = getComputedStyle(el);
    return { padding: s.paddingTop, background: s.backgroundColor };
  });
  expect(style.padding, "the plate's --space-3 padding is not applied inside a panel").not.toBe(
    "12px",
  );
  expect(style.background, "no opaque plate inside a panel").toBe("rgba(0, 0, 0, 0)");
});
