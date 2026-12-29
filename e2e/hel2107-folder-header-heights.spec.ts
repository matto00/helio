import { expect, test, type Page } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { cells } from "./support/nightly";
import { setPref } from "./support/hel1572-appearance-preferences";
import { file, post, seedFolder, seedPipeline, seedSource } from "./support/resourceFolders";

// HEL-2107 guard: a folder header row has one height on the sources, pipelines and connectors overview tables (it
// followed density on sources only), item rows keep their height, and the phone sheet's Unfiled title lines up with the
// folder rows. Measurements are logged as `M|...`; the item-row baselines were recorded on main (measurements.md).
// HEL-2127 extends it: at 390 px (touch gate) the folder header is the 44 px disclosure row (no density padding on top),
// the Unfiled header is as tall as a folder header at every width, the 1280 px folder header keeps its density height,
// and the extra rows keep their inset under the gate.
// One test per width x density, light at 1280 px and dark at 390 px (heights and alignment read no colour; each test has
// its own user: a page load is several requests against the 120/min limit).
test.describe.configure({ mode: "parallel", timeout: 90_000 });

const WIDTHS = [1280, 390] as const;
const DENSITIES = ["comfortable", "compact"] as const;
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

/** HEL-2127: folder header row heights at 1280 px (fine pointer), recorded before the phone change (measurements.md,
 *  equal to HEL-2107's). The touch-gate rule must not reach them. Tolerance 1 px. */
const DESKTOP_HEADER_BASELINE: Record<string, number> = {
  "sources|comfortable": 45,
  "pipelines|comfortable": 44.5,
  "connectors|comfortable": 44.5,
  "sources|compact": 37,
  "pipelines|compact": 36.5,
  "connectors|compact": 36.5,
};

interface Measured {
  header: number;
  pin: number;
  toggle: number;
  trigger: number;
  unfiled: number;
  unfiledTitle: number;
  item: number;
}

async function measureRows(page: Page, path: PageKind): Promise<Measured> {
  await page.goto(`/${path}`);
  const header = page
    .locator("main tbody[aria-label^='Folder'] tr.folder-table__header-row")
    .first();
  await expect(header).toBeVisible();
  await expect(
    page.locator("main tbody[aria-label='Unfiled'] tr.folder-table__header-row"),
  ).toBeVisible();
  await page.evaluate(() => document.fonts.ready);
  return page.evaluate(() => {
    const h = (el: Element | null) => (el as HTMLElement).getBoundingClientRect().height;
    const body = document.querySelector("main tbody[aria-label^='Folder']") as HTMLElement;
    const head = body.querySelector("tr.folder-table__header-row") as HTMLElement;
    const item = body.querySelector(
      "tr:not(.folder-table__header-row):not(.folder-table__extra-row)",
    ) as HTMLElement;
    const unfiled = document.querySelector(
      "main tbody[aria-label='Unfiled'] tr.folder-table__header-row",
    ) as HTMLElement;
    return {
      header: h(head),
      pin: h(head.querySelector(".folder-table__pin")),
      toggle: h(head.querySelector(".dashboard-list__folder-toggle")),
      trigger: h(head.querySelector(".actions-menu__trigger")),
      unfiled: h(unfiled),
      unfiledTitle: h(unfiled.querySelector(".dashboard-list__folder-static-title")),
      item: h(item),
    };
  });
}

for (const width of WIDTHS) {
  for (const density of DENSITIES) {
    const desktop = width === 1280;
    // sweep: the header rule differs between desktop and the phone touch gate
    for (const theme of cells([desktop ? "light" : "dark"], [desktop ? "dark" : "light"])) {
      test.describe(`${width} px, ${density}, ${theme}`, { tag: "@nightly" }, () => {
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

          const heights = {} as Record<PageKind, Measured>;
          for (const path of PAGES) {
            heights[path] = await measureRows(page, path);
            await expect(page.locator("html")).toHaveAttribute("data-density", density);
            await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
            const m = heights[path];
            console.log(
              `M|${width}|${density}|${theme}|${path}|header=${m.header}|pin=${m.pin}|toggle=${m.toggle}|trigger=${m.trigger}|unfiled=${m.unfiled}|unfiledTitle=${m.unfiledTitle}|item=${m.item}`,
            );
          }
          // HEL-2127: the Unfiled group header is as tall as a folder header on every table.
          for (const path of PAGES) {
            expect
              .soft(
                Math.abs(heights[path].unfiled - heights[path].header),
                `${path} Unfiled header ${heights[path].unfiled} vs folder header ${heights[path].header}`,
              )
              .toBeLessThanOrEqual(1);
            if (width === 390) {
              // Under the touch gate the header is the 44 px disclosure row itself (no density padding on top): 44 px
              // plus the row's 1 px collapsed border and the 0.5 px that keeps the trigger's hit region at 44 px.
              expect
                .soft(heights[path].header, `${path} phone folder header height`)
                .toBeGreaterThanOrEqual(43.5);
              expect
                .soft(heights[path].header, `${path} phone folder header height`)
                .toBeLessThanOrEqual(46);
              expect
                .soft(heights[path].toggle, `${path} disclosure keeps the 44 px target`)
                .toBeGreaterThanOrEqual(43.75);
            } else {
              expect
                .soft(
                  Math.abs(heights[path].header - DESKTOP_HEADER_BASELINE[`${path}|${density}`]),
                  `${path} desktop folder header ${heights[path].header} vs baseline`,
                )
                .toBeLessThanOrEqual(1);
            }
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

// sweep: the other theme runs nightly
for (const theme of cells(["dark"], ["light"])) {
  test.describe(`phone sheet Unfiled alignment, ${theme}`, { tag: "@nightly" }, () => {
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

// HEL-2127: the touch-gated header padding rule must not reach the extra rows (a failed move's message, the picker). At
// 390 px the sources table's failed-move row keeps its density inset above and below, as before the change.
for (const density of DENSITIES) {
  test.describe(`extra row inset at 390 px, ${density}`, () => {
    test.use({ viewport: { width: 390, height: 844 } });

    test("a failed move's message row keeps the sources table's density inset", async ({
      page,
      request,
    }) => {
      await registerAndLogin(page, request, {
        prefix: "hel2107",
        displayName: "HEL-2127 extra row",
        label: `x-${density}`,
        isolate: true,
      });
      const api = page.request;
      const moving = await seedSource(api, "Alpha move");
      const raw = await seedFolder(api, "source", "Raw");
      await seedFolder(api, "source", "Finance");
      await file(api, "data-sources", moving, raw);
      await setPref(api, { density });
      await page.route(`**/api/data-sources/${moving}/folder`, (route) =>
        route.request().method() === "PUT"
          ? route.fulfill({
              status: 500,
              contentType: "application/json",
              body: JSON.stringify({ message: "HEL-2127 injected move failure" }),
            })
          : route.continue(),
      );
      await page.goto("/sources");
      const main = page.locator("main");
      await main.getByRole("button", { name: "Move Alpha move", exact: true }).click();
      await main
        .getByRole("group", { name: "Move Alpha move to folder" })
        .getByRole("button", { name: "Finance", exact: true })
        .click();
      const pin = main.locator(".folder-table__pin--extra", {
        hasText: "HEL-2127 injected move failure",
      });
      await expect(pin).toBeVisible();
      const m = await pin.evaluate((el) => {
        const cs = getComputedStyle(el);
        const probe = document.createElement("div");
        probe.style.cssText = "position:absolute;padding-top:var(--density-row-pad-y)";
        document.body.appendChild(probe);
        const expected = parseFloat(getComputedStyle(probe).paddingTop);
        probe.remove();
        return { top: parseFloat(cs.paddingTop), bottom: parseFloat(cs.paddingBottom), expected };
      });
      console.log(`M|extra-row|${density}|top=${m.top} bottom=${m.bottom} expected=${m.expected}`);
      expect(m.expected).toBe(density === "compact" ? 4 : 8);
      expect(m.top, "extra row top inset").toBe(m.expected);
      expect(m.bottom, "extra row bottom inset").toBe(m.expected);
    });
  });
}

// HEL-2127: the header pin's zeroed padding is for the resting 44 px disclosure row only. While the header shows the
// rename input or the delete confirm, its controls keep the density inset above and below them, as before the change.
for (const density of DENSITIES) {
  test.describe(`rename and delete-confirm header insets at 390 px, ${density}`, () => {
    test.use({ viewport: { width: 390, height: 844 } });

    test("the rename input and the delete confirm keep the density inset below them", async ({
      page,
      request,
    }) => {
      await registerAndLogin(page, request, {
        prefix: "hel2107",
        displayName: "HEL-2127 states",
        label: `s-${density}`,
        isolate: true,
      });
      const api = page.request;
      const source = await seedSource(api, "Orders source");
      await file(api, "data-sources", source, await seedFolder(api, "source", "Raw data"));
      await setPref(api, { density });
      await page.goto("/sources");
      const group = page.locator("main").getByRole("rowgroup", { name: "Folder Raw data" });
      const trigger = group.getByRole("button", { name: "Raw data folder actions" });
      await expect(trigger).toBeVisible();
      await page.evaluate(() => document.fonts.ready);
      const gaps = (selector: string) =>
        group.evaluate((el, sel) => {
          const row = el.querySelector("tr.folder-table__header-row") as HTMLElement;
          const bottoms = [...row.querySelectorAll(sel)].map(
            (c) => row.getBoundingClientRect().bottom - c.getBoundingClientRect().bottom,
          );
          const probe = document.createElement("div");
          probe.style.cssText = "position:absolute;padding-top:var(--density-row-pad-y)";
          document.body.appendChild(probe);
          const expected = parseFloat(getComputedStyle(probe).paddingTop);
          probe.remove();
          return { row: row.getBoundingClientRect().height, bottoms, expected };
        }, selector);

      await trigger.click();
      await page.getByRole("menuitem", { name: "Rename folder" }).click();
      await expect(group.getByRole("textbox", { name: "Folder name" })).toBeVisible();
      const rename = await gaps(".dashboard-list__rename-input");
      console.log(
        `M|rename|${density}|row=${rename.row}|gap=${rename.bottoms}|expected=${rename.expected}`,
      );
      await page.keyboard.press("Escape");
      await trigger.click();
      await page.getByRole("menuitem", { name: "Delete folder" }).click();
      await expect(group.getByRole("button", { name: "Confirm", exact: true })).toBeVisible();
      const del = await gaps(
        ".dashboard-list__delete-confirm-btn, .dashboard-list__delete-cancel-btn",
      );
      console.log(`M|delete|${density}|row=${del.row}|gap=${del.bottoms}|expected=${del.expected}`);

      expect(del.bottoms.length).toBe(2);
      for (const gap of del.bottoms) {
        expect
          .soft(Math.abs(gap - del.expected), `delete confirm gap ${gap}`)
          .toBeLessThanOrEqual(1);
      }
      expect(rename.bottoms.length).toBe(1);
      expect
        .soft(
          Math.abs(rename.bottoms[0] - rename.expected),
          `rename input gap ${rename.bottoms[0]}`,
        )
        .toBeLessThanOrEqual(1);
    });
  });
}
