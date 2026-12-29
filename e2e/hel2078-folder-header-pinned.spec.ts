import { expect, test, type Locator, type Page } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { cells } from "./support/nightly";
import { file, post, seedFolder, seedPipeline, seedSource, CSRF } from "./support/resourceFolders";
import { bisectHitExtent } from "./support/touchTargetProbe";

// HEL-2078 -- at 390 px the folder header's actions menu sat at the far end of a horizontally scrolling table row, so a
// phone user had to scroll sideways to reach it. The header now stays pinned to the scroll container's visible width on
// the sources, pipelines and connectors overview tables, and its controls meet the 44 px touch floor under a coarse
// pointer (also on the 1024 px side lists). The 1280 px fine-pointer rendering and its folder requests are unchanged.
// Measurements are computed boxes, logged as `M|...`; screenshots go to e2e-evidence/HEL-2078 named by
// HEL2078_EVIDENCE_TAG (before/after).
// Headroom over Playwright's 30 s default: each test seeds, scrolls both ends and probes hit regions on a slow CI runner.
test.describe.configure({ mode: "parallel", timeout: 60_000 });

const AUTH = { prefix: "hel2078p", displayName: "HEL-2078 pinned" } as const;
const TAG = process.env.HEL2078_EVIDENCE_TAG ?? "after";
// Geometry and hit areas only: one theme.
const THEMES = cells(["light"], ["dark"]);

type Page3 = "sources" | "pipelines" | "connectors";
const PAGES: readonly { path: Page3; folder: string }[] = [
  { path: "sources", folder: "Raw data" },
  { path: "pipelines", folder: "Finance" },
  { path: "connectors", folder: "Payments" },
];

async function setTheme(page: Page, theme: string) {
  await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
}

/** Seeds two items of the page's kind, a folder holding the first, and returns the ids. */
async function seedPage(page: Page, path: Page3, folder: string) {
  const request = page.request;
  if (path === "connectors") {
    const ids: string[] = [];
    for (const name of ["Stripe conn", "Github conn"]) {
      const created = await post<{ id: string }>(request, "/api/connectors", {
        name,
        kind: "rest_api",
        baseUrl: `https://${name.split(" ")[0].toLowerCase()}.invalid`,
        credential: "",
        config: { authType: "none" },
      });
      ids.push(created.id);
    }
    const folderId = await seedFolder(request, "connector", folder);
    await file(request, "connectors", ids[0], folderId);
    return { itemId: ids[0], folderId };
  }
  const source = await seedSource(request, "Orders source");
  if (path === "sources") {
    const other = await seedSource(request, "Spare source");
    const folderId = await seedFolder(request, "source", folder);
    await file(request, "data-sources", source, folderId);
    return { itemId: other, folderId };
  }
  const pipeline = await seedPipeline(request, "Revenue pipeline", source);
  await seedPipeline(request, "Ops pipeline", source);
  const folderId = await seedFolder(request, "pipeline", folder);
  await file(request, "pipelines", pipeline, folderId);
  return { itemId: pipeline, folderId };
}

interface ScrollerGeometry {
  scrollWidth: number;
  clientWidth: number;
  left: number;
  right: number;
}

function scrollerOf(locator: Locator): Promise<ScrollerGeometry> {
  return locator.evaluate((el) => {
    let node: HTMLElement | null = el.parentElement;
    while (node && getComputedStyle(node).overflowX !== "auto") node = node.parentElement;
    if (!node) throw new Error("no overflow-x: auto ancestor");
    const rect = node.getBoundingClientRect();
    return {
      scrollWidth: node.scrollWidth,
      clientWidth: node.clientWidth,
      left: rect.left,
      right: rect.right,
    };
  });
}

function scrollScroller(locator: Locator, to: "start" | "end") {
  return locator.evaluate((el, target) => {
    let node: HTMLElement | null = el.parentElement;
    while (node && getComputedStyle(node).overflowX !== "auto") node = node.parentElement;
    if (!node) throw new Error("no overflow-x: auto ancestor");
    node.scrollLeft = target === "end" ? node.scrollWidth : 0;
  }, to);
}

async function box(locator: Locator) {
  const b = await locator.boundingBox();
  expect(b).not.toBeNull();
  return b!;
}

// sweep: the other theme runs nightly
for (const theme of THEMES) {
  for (const { path, folder } of PAGES) {
    test.describe(`${path} overview at 390 px, ${theme}`, { tag: "@nightly" }, () => {
      test.use({
        viewport: { width: 390, height: 844 },
        isMobile: true,
        hasTouch: true,
        deviceScaleFactor: 2,
      });

      test("the folder header stays reachable and pinned at both scroll ends", async ({
        page,
        request,
      }) => {
        await setTheme(page, theme);
        await registerAndLogin(page, request, {
          ...AUTH,
          label: `pin-${path}-${theme}`,
          isolate: true,
        });
        await seedPage(page, path, folder);
        await page.goto(`/${path}`);
        const main = page.locator("main");
        const group = main.getByRole("rowgroup", { name: `Folder ${folder}` });
        const toggle = group.locator(".dashboard-list__folder-toggle");
        const trigger = group.getByRole("button", { name: `${folder} folder actions` });
        await expect(trigger).toBeVisible();

        const geometry = await scrollerOf(trigger);
        // The premise: the table really does scroll sideways at this width.
        expect(geometry.scrollWidth).toBeGreaterThan(geometry.clientWidth);
        // And only the table scrolls: the page never does (a wide table must not leak through its scroll wrapper).
        const pageOverflow = await page.evaluate(() => ({
          doc: document.documentElement.scrollWidth - document.documentElement.clientWidth,
          main:
            (document.querySelector("main")?.scrollWidth ?? 0) -
            (document.querySelector("main")?.clientWidth ?? 0),
        }));
        expect(pageOverflow.doc).toBe(0);
        expect(pageOverflow.main).toBe(0);

        const samples: Record<string, { toggle: DOMRect; trigger: DOMRect }> = {};
        for (const end of ["start", "end"] as const) {
          await scrollScroller(trigger, end);
          const t = await box(toggle);
          const a = await box(trigger);
          samples[end] = { toggle: t as unknown as DOMRect, trigger: a as unknown as DOMRect };
          console.log(
            `M|${theme}|${path}|scroll-${end}|trigger x=${a.x.toFixed(1)} w=${a.width.toFixed(1)}|toggle x=${t.x.toFixed(1)} w=${t.width.toFixed(1)}|scroller ${geometry.left.toFixed(1)}..${geometry.right.toFixed(1)} sw=${geometry.scrollWidth} cw=${geometry.clientWidth}`,
          );
          const shotName = `${TAG}-${path}-${theme}-390-scroll-${end}.png`;
          await page.screenshot({ path: evidencePath("HEL-2078", shotName) });
          expect(a.x + a.width, `trigger inside the scroller at scroll ${end}`).toBeLessThanOrEqual(
            Math.min(geometry.right, 390) + 0.5,
          );
          expect(a.x).toBeGreaterThanOrEqual(geometry.left - 0.5);
          expect(t.x).toBeGreaterThanOrEqual(geometry.left - 0.5);
        }
        // Pinned: the menu does not shift when the table is scrolled.
        expect(Math.abs(samples.end.trigger.x - samples.start.trigger.x)).toBeLessThanOrEqual(1);
        expect(Math.abs(samples.end.toggle.x - samples.start.toggle.x)).toBeLessThanOrEqual(1);
      });

      test("the rename input stays pinned at the far scroll end", async ({ page, request }) => {
        await setTheme(page, theme);
        await registerAndLogin(page, request, {
          ...AUTH,
          label: `ren-${path}-${theme}`,
          isolate: true,
        });
        await seedPage(page, path, folder);
        await page.goto(`/${path}`);
        const main = page.locator("main");
        const group = main.getByRole("rowgroup", { name: `Folder ${folder}` });
        const trigger = group.getByRole("button", { name: `${folder} folder actions` });
        await expect(trigger).toBeVisible();
        await scrollScroller(trigger, "end");
        await trigger.click();
        await page.getByRole("menuitem", { name: "Rename folder" }).click();
        const input = group.getByRole("textbox", { name: "Folder name" });
        await expect(input).toBeVisible();
        const geometry = await scrollerOf(input);
        const b = await box(input);
        console.log(`M|${theme}|${path}|rename-input x=${b.x.toFixed(1)} w=${b.width.toFixed(1)}`);
        expect(b.x).toBeGreaterThanOrEqual(geometry.left - 0.5);
        expect(b.x + b.width).toBeLessThanOrEqual(Math.min(geometry.right, 390) + 0.5);
      });

      test("folder header controls meet the 44 px touch floor", async ({ page, request }) => {
        await setTheme(page, theme);
        await registerAndLogin(page, request, {
          ...AUTH,
          label: `tap-${path}-${theme}`,
          isolate: true,
        });
        await seedPage(page, path, folder);
        await page.goto(`/${path}`);
        const group = page.locator("main").getByRole("rowgroup", { name: `Folder ${folder}` });
        const toggle = group.locator(".dashboard-list__folder-toggle");
        const trigger = group.getByRole("button", { name: `${folder} folder actions` });
        await expect(trigger).toBeVisible();
        const coarse = await page.evaluate(() => matchMedia("(pointer: coarse)").matches);
        expect(coarse).toBe(true);
        for (const [name, control] of [
          ["toggle", toggle],
          ["trigger", trigger],
        ] as const) {
          // Bring it on screen first, so a result measures the target and not the sideways-scroll defect.
          await control.scrollIntoViewIfNeeded();
          const h = await bisectHitExtent(page, control, "y");
          const w = await bisectHitExtent(page, control, "x");
          console.log(`M|${theme}|${path}|touch-${name}|w=${w}|h=${h}`);
          expect(h).toBeGreaterThanOrEqual(44 - 0.25);
          expect(w).toBeGreaterThanOrEqual(44 - 0.25);
        }
        // The rename input and the delete confirm's buttons, shown in the header, reach the floor too.
        await trigger.click();
        await page.getByRole("menuitem", { name: "Rename folder" }).click();
        const input = group.getByRole("textbox", { name: "Folder name" });
        expect((await box(input)).height).toBeGreaterThanOrEqual(44 - 0.5);
        await page.keyboard.press("Escape");
        await trigger.click();
        await page.getByRole("menuitem", { name: "Delete folder" }).click();
        for (const label of ["Confirm", "Cancel"]) {
          const button = group.getByRole("button", { name: label, exact: true });
          const b = await box(button);
          console.log(`M|${theme}|${path}|touch-delete-${label}|h=${b.height}`);
          expect(b.height).toBeGreaterThanOrEqual(44 - 0.5);
        }
      });
    });
  }
}

// Coarse-pointer tablets still get the desktop side lists: their folder header controls meet the floor too.
// sweep: the other theme runs nightly
for (const theme of THEMES) {
  test.describe(
    `side lists at 1024 px with a coarse pointer, ${theme}`,
    { tag: "@nightly" },
    () => {
      test.use({ viewport: { width: 1024, height: 800 }, hasTouch: true });

      test("dashboards and pipelines side-list folder controls reach 44 px", async ({
        page,
        request,
      }) => {
        await setTheme(page, theme);
        await registerAndLogin(page, request, { ...AUTH, label: `side-${theme}`, isolate: true });
        const dash = await post<{ id: string }>(page.request, "/api/dashboards", {
          name: "Board one",
        });
        const dashFolder = await post<{ id: string }>(page.request, "/api/dashboard-folders", {
          name: "Boards",
        });
        const filed = await page.request.put(`/api/dashboards/${dash.id}/folder`, {
          data: { folderId: dashFolder.id },
          headers: CSRF,
        });
        expect(filed.status()).toBe(204);
        const source = await seedSource(page.request, "Side source");
        const pipeline = await seedPipeline(page.request, "Side pipeline", source);
        const pipelineFolder = await seedFolder(page.request, "pipeline", "Side folder");
        await file(page.request, "pipelines", pipeline, pipelineFolder);

        for (const [url, name] of [
          ["/dashboards", "Boards"],
          [`/pipelines/${pipeline}`, "Side folder"],
        ] as const) {
          await page.goto(url);
          const group = page.locator("aside.context-list").getByRole("region", {
            name: `Folder ${name}`,
          });
          const trigger = group.getByRole("button", { name: `${name} folder actions` });
          await expect(trigger).toBeVisible();
          const toggle = group.locator(".dashboard-list__folder-toggle");
          for (const [label, control] of [
            ["toggle", toggle],
            ["trigger", trigger],
          ] as const) {
            const h = await bisectHitExtent(page, control, "y");
            const w = await bisectHitExtent(page, control, "x");
            console.log(`M|${theme}|1024|${url.split("/")[1]}|touch-${label}|w=${w}|h=${h}`);
            expect(h).toBeGreaterThanOrEqual(44 - 0.25);
            expect(w).toBeGreaterThanOrEqual(44 - 0.25);
          }
        }
      });
    },
  );
}
