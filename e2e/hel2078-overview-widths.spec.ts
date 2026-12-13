import { expect, test, type Page } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { file, post, seedFolder, seedPipeline, seedSource } from "./support/resourceFolders";

// HEL-2078 review: the overview tables must not change outside the phone width except for the folder header, and no page
// may scroll sideways (a wide table must not leak through its scroll wrapper). At 768 px and above the sources table is
// laid out as before, so its row actions stay inside the scroller without a sideways scroll; at 700 px (the phone shell,
// where the table is narrower than before this change's 640 px rule applies) the pinned folder header still stays put.
// Measurements are logged as `M|...`.
// Each test seeds three kinds and visits three pages: headroom over Playwright's 30 s default for a slow CI runner.
test.describe.configure({ mode: "parallel", timeout: 90_000 });

const AUTH = { prefix: "hel2078w", displayName: "HEL-2078 widths" } as const;
const THEMES = ["light", "dark"] as const;
const WIDTHS = [390, 700, 768, 1100, 1280] as const;

/** How far the sources table scrolls sideways at each width, as measured on base before this change. */
const EXPECTED_SOURCES_SCROLLABLE: Record<number, number> = { 768: 19, 1100: 14, 1280: 0 };

async function setTheme(page: Page, theme: string) {
  await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
}

async function pageOverflow(page: Page) {
  return page.evaluate(() => {
    const main = document.querySelector("main");
    return {
      doc: document.documentElement.scrollWidth - document.documentElement.clientWidth,
      main: (main?.scrollWidth ?? 0) - (main?.clientWidth ?? 0),
    };
  });
}

for (const theme of THEMES) {
  for (const width of WIDTHS) {
    test.describe(`overview pages at ${width} px, ${theme}`, () => {
      test.use({ viewport: { width, height: 900 } });

      test("no page scrolls sideways, and the folder menu stays inside its scroller", async ({
        page,
        request,
      }) => {
        await setTheme(page, theme);
        await registerAndLogin(page, request, {
          ...AUTH,
          label: `w${width}-${theme}`,
          isolate: true,
        });
        const api = page.request;
        const source = await seedSource(api, "Orders source");
        const spare = await seedSource(api, "Spare source");
        const sourceFolder = await seedFolder(api, "source", "Raw data");
        await file(api, "data-sources", source, sourceFolder);
        const pipeline = await seedPipeline(api, "Revenue pipeline", spare);
        await seedPipeline(api, "Ops pipeline", spare);
        const pipelineFolder = await seedFolder(api, "pipeline", "Finance");
        await file(api, "pipelines", pipeline, pipelineFolder);
        const connector = await post<{ id: string }>(api, "/api/connectors", {
          name: "Stripe conn",
          kind: "rest_api",
          baseUrl: "https://stripe.invalid",
          credential: "",
          config: { authType: "none" },
        });
        const connectorFolder = await seedFolder(api, "connector", "Payments");
        await file(api, "connectors", connector.id, connectorFolder);

        for (const [path, folder] of [
          ["sources", "Raw data"],
          ["pipelines", "Finance"],
          ["connectors", "Payments"],
        ] as const) {
          await page.goto(`/${path}`);
          const trigger = page
            .locator("main")
            .getByRole("button", { name: `${folder} folder actions` });
          await expect(trigger).toBeVisible();
          const overflow = await pageOverflow(page);
          console.log(
            `M|${theme}|${width}|${path}|page overflow doc=${overflow.doc} main=${overflow.main}`,
          );
          expect(overflow, `${path} page overflow`).toEqual({ doc: 0, main: 0 });

          for (const end of ["start", "end"] as const) {
            const geometry = await trigger.evaluate((el, to) => {
              let node: HTMLElement | null = el.parentElement;
              while (node && getComputedStyle(node).overflowX !== "auto") node = node.parentElement;
              if (!node) throw new Error("no overflow-x: auto ancestor");
              node.scrollLeft = to === "end" ? node.scrollWidth : 0;
              const r = node.getBoundingClientRect();
              const t = el.getBoundingClientRect();
              return {
                left: r.left,
                right: r.right,
                triggerLeft: t.left,
                triggerRight: t.right,
                scrollWidth: node.scrollWidth,
                clientWidth: node.clientWidth,
              };
            }, end);
            console.log(
              `M|${theme}|${width}|${path}|scroll-${end}|trigger ${geometry.triggerLeft.toFixed(1)}..${geometry.triggerRight.toFixed(1)}|scroller ${geometry.left.toFixed(1)}..${geometry.right.toFixed(1)} sw=${geometry.scrollWidth} cw=${geometry.clientWidth}`,
            );
            expect(
              geometry.triggerLeft,
              `${path} trigger left at scroll ${end}`,
            ).toBeGreaterThanOrEqual(geometry.left - 0.5);
            expect(
              geometry.triggerRight,
              `${path} trigger right at scroll ${end}`,
            ).toBeLessThanOrEqual(geometry.right + 0.5);
          }
        }

        if (width >= 768) {
          // Sources row actions: reachable without a sideways scroll, as before this change.
          await page.goto("/sources");
          const row = page.getByRole("row", { name: /Spare source/ });
          await expect(row).toBeVisible();
          const reach = await row.evaluate((tr) => {
            let node: HTMLElement | null = tr.parentElement;
            while (node && getComputedStyle(node).overflowX !== "auto") node = node.parentElement;
            if (!node) throw new Error("no overflow-x: auto ancestor");
            const buttons = [...tr.querySelectorAll("button")];
            const last = buttons[buttons.length - 1].getBoundingClientRect();
            return {
              lastRight: last.right,
              scrollerRight: node.getBoundingClientRect().right,
              names: buttons.map((b) => (b.textContent ?? "").trim()),
              scrollable: node.scrollWidth - node.clientWidth,
            };
          });
          console.log(
            `M|${theme}|${width}|sources|row-actions ${reach.names.join("/")}|last right=${reach.lastRight.toFixed(1)}|scroller right=${reach.scrollerRight.toFixed(1)}|scrollable=${reach.scrollable}`,
          );
          // Compared against the same page on base (b0c27d808) in the review round: identical at 768, 1100 and 1280.
          expect(reach.scrollable).toBe(EXPECTED_SOURCES_SCROLLABLE[width]);
        }
      });
    });
  }
}

// HEL-2097 owner item 3: every spec above seeds folders, so none noticed a folder-only rule leaking to a table with no
// folders (CI's `hel1605-row-delete-confirm` "375px: I14": the sources phone rule widened every sources table to 840 px).
// For a user with NO folders each table keeps its base geometry at 375 and 390 px: the table's width relative to its
// scroll wrapper's visible width. The numbers are the base geometry of this branch before any HEL-2097 change.
/** The table's offsetWidth with no folders, as a function of its scroll wrapper's clientWidth: the sources table fits
 *  its wrapper (a folder-only 840 px rule must not reach it); pipelines and connectors keep their own base min-widths
 *  (measured on this branch's HEAD before any HEL-2097 change: 700 and 880 px at both widths). */
const BASE_TABLE_WIDTH: Record<string, (wrapper: number) => number> = {
  sources: (wrapper) => wrapper,
  pipelines: () => 700,
  connectors: () => 880,
};

for (const width of [375, 390] as const) {
  test.describe(`overview tables with no folders at ${width} px`, () => {
    test.use({ viewport: { width, height: 900 } });

    test("each table keeps its base geometry", async ({ page, request }) => {
      await registerAndLogin(page, request, { ...AUTH, label: `nofolder-${width}`, isolate: true });
      const api = page.request;
      const source = await seedSource(api, "Orders source");
      await seedPipeline(api, "Revenue pipeline", source);
      await post(api, "/api/connectors", {
        name: "Stripe conn",
        kind: "rest_api",
        baseUrl: "https://stripe.invalid",
        credential: "",
        config: { authType: "none" },
      });
      for (const path of ["sources", "pipelines", "connectors"] as const) {
        await page.goto(`/${path}`);
        await expect(page.locator("main table").first()).toBeVisible();
        const g = await page
          .locator("main table")
          .first()
          .evaluate((table) => {
            let node: HTMLElement | null = table.parentElement;
            while (node && getComputedStyle(node).overflowX !== "auto") node = node.parentElement;
            if (!node) throw new Error("no overflow-x: auto ancestor");
            const t = table as HTMLElement;
            return {
              table: t.offsetWidth,
              wrapper: node.clientWidth,
              rows: t.querySelectorAll("tbody tr").length,
            };
          });
        console.log(
          `M|nofolder|${width}|${path}|table=${g.table} wrapper=${g.wrapper} rows=${g.rows}`,
        );
        expect(g.rows, `${path} rows`).toBeGreaterThan(0);
        expect(g.table, `${path} table width relative to its scroller`).toBe(
          BASE_TABLE_WIDTH[path](g.wrapper),
        );
      }
    });
  });
}
