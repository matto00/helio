import { expect, test, type Page } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { setPref } from "./support/hel1572-appearance-preferences";
import { file, post, seedFolder, seedPipeline, seedSource } from "./support/resourceFolders";

// HEL-2107 guard: a folder header row has one height on the sources, pipelines and connectors overview tables (it
// followed density on sources only), item rows keep their height, and the phone sheet's Unfiled title lines up with the
// folder rows. Measurements are logged as `M|...`; the item-row baselines were recorded on main (measurements.md).
// One test per width x density x theme (each with its own user: a page load is several requests against the 120/min limit).
test.describe.configure({ mode: "parallel", timeout: 90_000 });

const WIDTHS = [1280, 390] as const;
const DENSITIES = ["comfortable", "compact"] as const;
const THEMES = ["light", "dark"] as const;
const PAGES = ["sources", "pipelines", "connectors"] as const;
type PageKind = (typeof PAGES)[number];

/** Item-row heights recorded on main (key: `${page}|${width}|${density}`). Tolerance 1 px: web-font swap reflows ~1 px. */
const ITEM_ROW_BASELINE: Record<string, number> = {
  "sources|1280|comfortable": 42,
  "pipelines|1280|comfortable": 41.5,
  "connectors|1280|comfortable": 48.5,
  "sources|1280|compact": 34,
  "pipelines|1280|compact": 33.5,
  "connectors|1280|compact": 40.5,
  "sources|390|comfortable": 42,
  "pipelines|390|comfortable": 52.5,
  "connectors|390|comfortable": 49,
  "sources|390|compact": 34,
  "pipelines|390|compact": 44.5,
  "connectors|390|compact": 41,
};

async function seed(page: Page) {
  const request = page.request;
  const source = await seedSource(request, "Orders source");
  await seedSource(request, "Spare source");
  const sourceFolder = await seedFolder(request, "source", "Raw data");
  await file(request, "data-sources", source, sourceFolder);
  const pipeline = await seedPipeline(request, "Revenue pipeline", source);
  await seedPipeline(request, "Ops pipeline", source);
  const pipelineFolder = await seedFolder(request, "pipeline", "Finance");
  await file(request, "pipelines", pipeline, pipelineFolder);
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
  const connectorFolder = await seedFolder(request, "connector", "Payments");
  await file(request, "connectors", ids[0], connectorFolder);
}

async function measureRows(page: Page, path: PageKind) {
  await page.goto(`/${path}`);
  const header = page
    .locator("main tbody[aria-label^='Folder'] tr.folder-table__header-row")
    .first();
  await expect(header).toBeVisible();
  await page.evaluate(() => document.fonts.ready);
  return page.evaluate(() => {
    const body = document.querySelector("main tbody[aria-label^='Folder']") as HTMLElement;
    const head = body.querySelector("tr.folder-table__header-row") as HTMLElement;
    const item = body.querySelector(
      "tr:not(.folder-table__header-row):not(.folder-table__extra-row)",
    ) as HTMLElement;
    return {
      header: head.getBoundingClientRect().height,
      item: item.getBoundingClientRect().height,
    };
  });
}

for (const width of WIDTHS) {
  for (const density of DENSITIES) {
    for (const theme of THEMES) {
      test.describe(`${width} px, ${density}, ${theme}`, () => {
        test.use({ viewport: { width, height: 900 } });

        test("folder header rows share one height and item rows keep theirs", async ({
          page,
          request,
        }) => {
          await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
          await registerAndLogin(page, request, {
            prefix: "hel2107",
            displayName: "HEL-2107 heights",
            label: `h-${width}-${density}-${theme}`,
            isolate: true,
          });
          await seed(page);
          await setPref(page.request, { density });

          const heights = {} as Record<PageKind, { header: number; item: number }>;
          for (const path of PAGES) {
            heights[path] = await measureRows(page, path);
            await expect(page.locator("html")).toHaveAttribute("data-density", density);
            await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
            console.log(
              `M|${width}|${density}|${theme}|${path}|header=${heights[path].header}|item=${heights[path].item}`,
            );
          }
          const headers = PAGES.map((p) => heights[p].header);
          const spread = Math.max(...headers) - Math.min(...headers);
          expect
            .soft(
              spread,
              `folder header heights ${PAGES.map((p, i) => `${p}=${headers[i]}`).join(" ")}`,
            )
            .toBeLessThanOrEqual(1);
          for (const path of PAGES) {
            const baseline = ITEM_ROW_BASELINE[`${path}|${width}|${density}`];
            if (baseline === undefined) continue;
            expect
              .soft(
                Math.abs(heights[path].item - baseline),
                `${path} item row height vs main ${baseline}`,
              )
              .toBeLessThanOrEqual(1);
          }
        });
      });
    }
  }
}

for (const theme of THEMES) {
  test.describe(`phone sheet Unfiled alignment, ${theme}`, () => {
    test.use({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true });

    test("the Unfiled title lines up with the folder row and its chevron", async ({
      page,
      request,
    }) => {
      await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
      await registerAndLogin(page, request, {
        prefix: "hel2107",
        displayName: "HEL-2107 unfiled",
        label: `u-${theme}`,
        isolate: true,
      });
      const source = await seedSource(page.request, "Orders source");
      await seedSource(page.request, "Spare source");
      await file(
        page.request,
        "data-sources",
        source,
        await seedFolder(page.request, "source", "Raw data"),
      );
      await page.goto("/sources");
      await page.getByRole("button", { name: /^Switch data sources/i }).click();
      const dialog = page.getByRole("dialog");
      await expect(dialog).toBeVisible();
      const toggle = dialog.locator(".mobile-nav-sheet__folder-toggle");
      const title = dialog.locator(".mobile-nav-sheet__folder-title");
      await expect(title).toBeVisible();
      await page.evaluate(() => document.fonts.ready);
      const g = await page.evaluate(() => {
        const box = (el: Element) => el.getBoundingClientRect();
        const toggleEl = document.querySelector(".mobile-nav-sheet__folder-toggle") as HTMLElement;
        const titleEl = document.querySelector(".mobile-nav-sheet__folder-title") as HTMLElement;
        const chevron = toggleEl.querySelector("svg") as Element;
        const text = titleEl.querySelector(".mobile-nav-sheet__folder-name") as Element;
        return {
          rowLeft: { toggle: box(toggleEl).left, title: box(titleEl).left },
          height: { toggle: box(toggleEl).height, title: box(titleEl).height },
          chevronLeft: box(chevron).left,
          textLeft: box(text).left,
        };
      });
      console.log(
        `M|unfiled|${theme}|row left toggle=${g.rowLeft.toggle} title=${g.rowLeft.title}|chevron=${g.chevronLeft}|text=${g.textLeft}|height toggle=${g.height.toggle} title=${g.height.title}`,
      );
      await expect(toggle).toBeVisible();
      expect
        .soft(g.rowLeft.title, "title row shares the folder row's left edge")
        .toBeCloseTo(g.rowLeft.toggle, 1);
      expect
        .soft(g.height.title, "title row shares the folder row's height")
        .toBeCloseTo(g.height.toggle, 0);
      expect
        .soft(
          Math.abs(g.textLeft - g.chevronLeft),
          "Unfiled text starts at the chevron's left edge",
        )
        .toBeLessThanOrEqual(0.5);
    });
  });
}
