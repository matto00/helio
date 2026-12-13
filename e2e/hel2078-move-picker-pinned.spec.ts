import { expect, test, type Locator, type Page } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { setPref } from "./support/hel1572-appearance-preferences";
import { file, post, saved, seedFolder, seedPipeline, seedSource } from "./support/resourceFolders";

// HEL-2078 fold-in 1 -- at 390 px the "Move to" picker of an overview table row used to open in the table row's own
// (wide, horizontally scrolling) cell: on /sources its options sat about 500 px to the right of the row's actions, off
// the visible width. The picker's row is now pinned to the scroller's visible width like the folder header, and its
// options and Cancel meet the 44 px touch floor under a coarse pointer. At 1280 px with a fine pointer the sources picker
// renders exactly as before: its inset inside its row equals the density token, in Comfortable and Compact.
// HEL-2097: at 390 px the picker is now a bottom sheet (its group sits inside the dialog, so the "scroller" the helper
// finds below is the dialog's own, the full viewport). The checks here still hold (in view, 44 px full-width rows,
// filing works); the sheet's own assertions live in hel2097-move-picker-sheet.spec.ts, and the 1280 px half below is
// unchanged. Measurements are logged as `M|...`.
// Headroom over Playwright's 30 s default: each test seeds, opens the picker and files an item on a slow CI runner.
test.describe.configure({ mode: "parallel", timeout: 60_000 });

const AUTH = { prefix: "hel2078m", displayName: "HEL-2078 move picker" } as const;
const THEMES = ["light", "dark"] as const;
type Kind = "sources" | "pipelines" | "connectors";
const PAGES: readonly { kind: Kind; moving: string }[] = [
  { kind: "sources", moving: "Spare source" },
  { kind: "pipelines", moving: "Ops pipeline" },
  { kind: "connectors", moving: "Github conn" },
];
const FOLDER_KIND = { sources: "source", pipelines: "pipeline", connectors: "connector" } as const;
const SEGMENT = {
  sources: "data-sources",
  pipelines: "pipelines",
  connectors: "connectors",
} as const;

async function seed(page: Page, kind: Kind, moving: string) {
  const api = page.request;
  let filed: string;
  let movingId: string;
  if (kind === "connectors") {
    const make = async (name: string) =>
      (
        await post<{ id: string }>(api, "/api/connectors", {
          name,
          kind: "rest_api",
          baseUrl: `https://${name.split(" ")[0].toLowerCase()}.invalid`,
          credential: "",
          config: { authType: "none" },
        })
      ).id;
    filed = await make("Stripe conn");
    movingId = await make(moving);
  } else {
    const source = await seedSource(api, "Orders source");
    if (kind === "sources") {
      filed = source;
      movingId = await seedSource(api, moving);
    } else {
      filed = await seedPipeline(api, "Revenue pipeline", source);
      movingId = await seedPipeline(api, moving, source);
    }
  }
  const raw = await seedFolder(api, FOLDER_KIND[kind], "Raw");
  await seedFolder(api, FOLDER_KIND[kind], "Finance");
  await seedFolder(api, FOLDER_KIND[kind], "Q1");
  await file(api, SEGMENT[kind], filed, raw);
  return movingId;
}

function scrollerBox(locator: Locator) {
  return locator.evaluate((el) => {
    let node: HTMLElement | null = el.parentElement;
    while (node && getComputedStyle(node).overflowX !== "auto") node = node.parentElement;
    if (!node) throw new Error("no overflow-x: auto ancestor");
    const rect = node.getBoundingClientRect();
    return { left: rect.left, right: rect.right, scrollLeft: node.scrollLeft };
  });
}

for (const theme of THEMES) {
  for (const { kind, moving } of PAGES) {
    test.describe(`${kind} Move to picker at 390 px, ${theme}`, () => {
      test.use({
        viewport: { width: 390, height: 844 },
        isMobile: true,
        hasTouch: true,
        deviceScaleFactor: 2,
      });

      test("every option and Cancel are in view, meet the 44 px floor, and filing works", async ({
        page,
        request,
      }) => {
        await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
        await registerAndLogin(page, request, {
          ...AUTH,
          label: `mp-${kind}-${theme}`,
          isolate: true,
        });
        await seed(page, kind, moving);
        await page.goto(`/${kind}`);
        const main = page.locator("main");
        await expect(main.getByRole("rowgroup", { name: "Folder Raw" })).toBeVisible();

        // Reach the row's actions: scroll the table sideways to its end, as a phone user has to.
        const anchor = main.getByRole("rowgroup", { name: "Folder Raw" }).getByRole("button", {
          name: /Raw folder actions/,
        });
        await anchor.evaluate((el) => {
          let node: HTMLElement | null = el.parentElement;
          while (node && getComputedStyle(node).overflowX !== "auto") node = node.parentElement;
          if (node) node.scrollLeft = node.scrollWidth;
        });
        if (kind === "connectors") {
          await main.getByRole("button", { name: `${moving} actions` }).click();
          await page.getByRole("menuitem", { name: "Move to…" }).click();
        } else {
          await main.getByRole("button", { name: `Move ${moving}`, exact: true }).click();
        }
        const group = main.getByRole("group", { name: `Move ${moving} to folder` });
        await expect(group).toBeVisible();

        const scroller = await scrollerBox(group);
        const controls = group.getByRole("button");
        const count = await controls.count();
        expect(count).toBe(5); // Raw, Finance, Q1, Unfiled, Cancel
        const names: string[] = [];
        for (let i = 0; i < count; i++) {
          const control = controls.nth(i);
          const name = ((await control.textContent()) ?? "").trim();
          names.push(name);
          const b = (await control.boundingBox())!;
          console.log(
            `M|${theme}|${kind}|${name}|x=${b.x.toFixed(1)} w=${b.width.toFixed(1)} h=${b.height.toFixed(1)}|scroller ${scroller.left.toFixed(1)}..${scroller.right.toFixed(1)} scrollLeft=${scroller.scrollLeft}`,
          );
          expect(b.x, `${name} left edge inside the scroller and viewport`).toBeGreaterThanOrEqual(
            Math.max(scroller.left, 0) - 0.5,
          );
          expect(
            b.x + b.width,
            `${name} right edge inside the scroller and viewport`,
          ).toBeLessThanOrEqual(Math.min(scroller.right, 390) + 0.5);
          // DESIGN.md section 3: a 44 px target in both directions, so a short name such as "Q1" clears it too.
          expect(b.height, `${name} height`).toBeGreaterThanOrEqual(43.5);
          expect(b.width, `${name} width`).toBeGreaterThanOrEqual(43.5);
        }
        expect(names).toEqual(["Raw", "Finance", "Q1", "Unfiled", "Cancel"]);
        const shot = `${process.env.HEL2078_EVIDENCE_TAG ?? "after"}-move-picker-${kind}-${theme}-390.png`;
        await page.screenshot({ path: evidencePath("HEL-2078", shot) });

        await saved(page, "PUT", "/folder", () =>
          group.getByRole("button", { name: "Finance", exact: true }).click(),
        );
        await expect(
          main.getByRole("rowgroup", { name: "Folder Finance" }).getByText(moving),
        ).toBeVisible();
      });
    });
  }
}

// Fold-in 1, desktop half: at 1280 px with a fine pointer the sources picker keeps the cell inset it had before the
// pinned wrapper existed (`.source-list-table td`: density row padding above and below, space-2 beside). A named,
// durable check of the `--folder-pin-extra-pad-*` variables the sources scroller sets: dropping them turns it red.
for (const density of ["comfortable", "compact"] as const) {
  test.describe(`sources Move to picker at 1280 px, ${density}`, () => {
    test.use({ viewport: { width: 1280, height: 900 } });

    test("the picker's inset inside its row equals the density row padding", async ({
      page,
      request,
    }) => {
      await registerAndLogin(page, request, {
        ...AUTH,
        label: `mp-1280-${density}`,
        isolate: true,
      });
      await seed(page, "sources", "Spare source");
      await setPref(page.request, { density });
      await page.goto("/sources");
      await expect(page.locator("html")).toHaveAttribute("data-density", density);
      const main = page.locator("main");
      await main.getByRole("button", { name: "Move Spare source", exact: true }).click();
      const group = main.getByRole("group", { name: "Move Spare source to folder" });
      await expect(group).toBeVisible();
      const m = await group.evaluate((el) => {
        const row = el.closest("tr")!.getBoundingClientRect();
        const g = el.getBoundingClientRect();
        const probe = document.createElement("div");
        probe.style.cssText = "position:absolute;padding:var(--density-row-pad-y) var(--space-2)";
        document.body.appendChild(probe);
        const cs = getComputedStyle(probe);
        const expected = { y: parseFloat(cs.paddingTop), x: parseFloat(cs.paddingLeft) };
        probe.remove();
        return {
          top: g.top - row.top,
          bottom: row.bottom - g.bottom,
          left: g.left - row.left,
          height: g.height,
          expected,
        };
      });
      console.log(
        `M|${density}|sources-1280|top=${m.top} bottom=${m.bottom} left=${m.left} height=${m.height}|expected y=${m.expected.y} x=${m.expected.x}`,
      );
      // Within 1 px: the collapsed 1 px row border shifts the row box by half a pixel.
      expect(Math.abs(m.top - m.expected.y)).toBeLessThanOrEqual(1);
      expect(Math.abs(m.bottom - m.expected.y)).toBeLessThanOrEqual(1);
      expect(Math.abs(m.left - m.expected.x)).toBeLessThanOrEqual(1);
      expect(m.expected.y).toBe(density === "compact" ? 4 : 8);
      // Fine pointer: the options keep their compact size (the 44 px floor is a coarse-pointer rule).
      const option = group.getByRole("button", { name: "Finance", exact: true });
      expect((await option.boundingBox())!.height).toBeLessThan(40);
    });
  });
}
