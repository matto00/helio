import { expect, test, type Locator, type Page, type Route } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { file, post, seedFolder, seedPipeline, seedSource } from "./support/resourceFolders";

// HEL-2108 -- a failed "Move to folder" on the sources, pipelines and connectors overview tables shows an inline error
// row under the item (HEL-2035, pinned to the scroller's visible width by HEL-2078). Only jest covered it. Here the
// move is failed with page.route (a 500 on that one item's PUT .../folder; the backend is never broken) and, at 1280
// and 390 px, the row is checked to sit directly under the moved item, be readable (visible, in the viewport, inside
// the table's own scroller, text not overflowing its block), the item to stay in its group, and the designed recovery
// to work. The code designs no Retry or dismiss button: the row is cleared by opening "Move to" again, so "dismiss" is
// re-opening then cancelling the picker, and "retry" is re-opening and picking again once the route is removed.
test.describe.configure({ mode: "parallel" });

const AUTH = { prefix: "hel2108", displayName: "HEL-2108 move error" } as const;
const MESSAGE = "HEL-2108 injected move failure";
type Kind = "sources" | "pipelines" | "connectors";
const KINDS: readonly { kind: Kind; tag: string }[] = [
  { kind: "sources", tag: "src" },
  { kind: "pipelines", tag: "pipe" },
  { kind: "connectors", tag: "conn" },
];
const FOLDER_KIND = { sources: "source", pipelines: "pipeline", connectors: "connector" } as const;
const SEGMENT = {
  sources: "data-sources",
  pipelines: "pipelines",
  connectors: "connectors",
} as const;
const WIDTHS = [
  { label: "1280", use: { viewport: { width: 1280, height: 900 } } },
  {
    label: "390",
    use: { viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true },
  },
] as const;

interface Names {
  moving: string;
  neighbour: string;
  spare: string;
}

/** Folders Raw and Finance; the item under test and its neighbour filed in Raw, a third item unfiled. */
async function seed(page: Page, kind: Kind, names: Names): Promise<string> {
  const api = page.request;
  const ids: string[] = [];
  if (kind === "connectors") {
    for (const name of [names.moving, names.neighbour, names.spare]) {
      ids.push(
        (
          await post<{ id: string }>(api, "/api/connectors", {
            name,
            kind: "rest_api",
            baseUrl: `https://${name.split(" ")[0].toLowerCase()}.invalid`,
            credential: "",
            config: { authType: "none" },
          })
        ).id,
      );
    }
  } else {
    const source = await seedSource(api, "Orders source");
    for (const name of [names.moving, names.neighbour, names.spare]) {
      ids.push(
        kind === "sources" ? await seedSource(api, name) : await seedPipeline(api, name, source),
      );
    }
  }
  const raw = await seedFolder(api, FOLDER_KIND[kind], "Raw");
  await seedFolder(api, FOLDER_KIND[kind], "Finance");
  await file(api, SEGMENT[kind], ids[0], raw);
  await file(api, SEGMENT[kind], ids[1], raw);
  return ids[0];
}

/** The item's own row inside a folder group (never an extra row such as the picker or the error). */
function itemRow(page: Page, folder: string, name: string): Locator {
  return page
    .locator("main")
    .getByRole("rowgroup", { name: `Folder ${folder}` })
    .locator("tr:not(.folder-table__extra-row)")
    .filter({ hasText: name });
}

async function openMove(page: Page, kind: Kind, name: string) {
  const main = page.locator("main");
  if (kind === "connectors") {
    await main.getByRole("button", { name: `${name} actions` }).click();
    await page.getByRole("menuitem", { name: "Move to…" }).click();
  } else {
    await main.getByRole("button", { name: `Move ${name}`, exact: true }).click();
  }
  const group = page.getByRole("group", { name: `Move ${name} to folder` });
  await expect(group).toBeVisible();
  return group;
}

/** Geometry of the error message against its own `overflow-x: auto` scroller, the viewport and the pinned header. */
function measure(message: Locator) {
  return message.evaluate((p) => {
    let scroller: HTMLElement | null = p.parentElement;
    while (scroller && getComputedStyle(scroller).overflowX !== "auto") {
      scroller = scroller.parentElement;
    }
    if (!scroller) throw new Error("no overflow-x: auto ancestor");
    const m = p.getBoundingClientRect();
    const s = scroller.getBoundingClientRect();
    const header = p
      .closest("tbody")!
      .querySelector(".folder-table__header-row")!
      .getBoundingClientRect();
    const cs = getComputedStyle(p);
    return {
      left: m.left,
      right: m.right,
      top: m.top,
      height: m.height,
      scrollerLeft: s.left,
      scrollerRight: s.right,
      headerBottom: header.bottom,
      scrollLeft: scroller.scrollLeft,
      scrollWidth: p.scrollWidth,
      clientWidth: p.clientWidth,
      visibility: cs.visibility,
      opacity: cs.opacity,
      viewportWidth: window.innerWidth,
    };
  });
}

async function expectReadable(message: Locator, where: string) {
  await expect(message, where).toBeVisible();
  await expect(message, where).toBeInViewport();
  const m = await measure(message);
  expect(m.height, `${where} height`).toBeGreaterThan(0);
  expect(m.visibility, `${where} visibility`).toBe("visible");
  expect(Number(m.opacity), `${where} opacity`).toBeGreaterThan(0);
  expect(m.left, `${where} left inside the scroller`).toBeGreaterThanOrEqual(m.scrollerLeft - 0.5);
  expect(m.right, `${where} right inside the scroller`).toBeLessThanOrEqual(m.scrollerRight + 0.5);
  expect(m.left, `${where} left inside the viewport`).toBeGreaterThanOrEqual(-0.5);
  expect(m.right, `${where} right inside the viewport`).toBeLessThanOrEqual(m.viewportWidth + 0.5);
  expect(m.scrollWidth, `${where} text not overflowing its block`).toBeLessThanOrEqual(
    m.clientWidth,
  );
  // Sanity only: the folder header is sticky horizontally, so this cannot show readability by itself.
  expect(m.top, `${where} below the folder header`).toBeGreaterThanOrEqual(m.headerBottom - 0.5);
  return m;
}

for (const { kind, tag } of KINDS) {
  for (const { label, use } of WIDTHS) {
    test.describe(`${kind} move error at ${label} px`, () => {
      test.use(use);

      test("a failed move shows the error under the item, keeps it in place, and recovers", async ({
        page,
        request,
      }) => {
        const names: Names = {
          moving: `Alpha move ${tag}`,
          neighbour: `Beta neighbour ${tag}`,
          spare: `Gamma spare ${tag}`,
        };
        await registerAndLogin(page, request, {
          ...AUTH,
          label: `err-${kind}-${label}`,
          isolate: true,
        });
        const movingId = await seed(page, kind, names);
        const url = `**/api/${SEGMENT[kind]}/${movingId}/folder`;
        let hits = 0;
        const fail = (route: Route) => {
          if (route.request().method() !== "PUT") return route.continue();
          hits += 1;
          return route.fulfill({
            status: 500,
            contentType: "application/json",
            body: JSON.stringify({ message: MESSAGE }),
          });
        };
        await page.route(url, fail);

        await page.goto(`/${kind}`);
        const main = page.locator("main");
        await expect(main.getByRole("rowgroup", { name: "Folder Raw" })).toBeVisible();
        const moving = itemRow(page, "Raw", names.moving);
        await expect(moving).toHaveCount(1);

        // Fail the move: Raw -> Finance.
        let group = await openMove(page, kind, names.moving);
        await group.getByRole("button", { name: "Finance", exact: true }).click();
        const message = main.getByText(MESSAGE, { exact: true });
        await expect(message).toHaveCount(1);
        expect(hits, "the failing PUT left the page exactly once").toBe(1);

        // (a) The row is the moved item's own following row, and nowhere else.
        const errorRow = moving.locator("xpath=following-sibling::tr[1]");
        await expect(errorRow).toHaveClass(/folder-table__extra-row/);
        await expect(errorRow).toContainText(MESSAGE);
        await expect(errorRow.locator("xpath=preceding-sibling::tr[1]")).toContainText(
          names.moving,
        );
        await expect(main.locator(".folder-table__extra-row")).toHaveCount(1);

        // (c) The optimistic move was rolled back: the item is still in Raw, not in Finance.
        await expect(itemRow(page, "Raw", names.moving)).toHaveCount(1);
        await expect(itemRow(page, "Finance", names.moving)).toHaveCount(0);

        // (b) Readable. At 390 px: with the row brought into view, at scrollLeft 0 and at the scroller's right end.
        const scrollTable = (end: boolean) =>
          message.evaluate((p, toEnd) => {
            let node: HTMLElement | null = p.parentElement;
            while (node && getComputedStyle(node).overflowX !== "auto") node = node.parentElement;
            if (node) node.scrollLeft = toEnd ? node.scrollWidth : 0;
          }, end);
        await moving.scrollIntoViewIfNeeded();
        await scrollTable(false); // clicking the row's actions may have scrolled the table sideways
        const atStart = await expectReadable(message, `${kind} ${label} scrollLeft 0`);
        expect(atStart.scrollLeft).toBe(0);
        if (label === "390") {
          await scrollTable(true);
          const atEnd = await expectReadable(message, `${kind} ${label} right end`);
          expect(atEnd.scrollLeft, "the table scrolls sideways at 390 px").toBeGreaterThan(0);
        }
        await page.screenshot({
          path: evidencePath("HEL-2108", `move-error-${kind}-${label}.png`),
        });

        // Dismiss: opening "Move to" again clears the row; cancelling leaves none behind.
        group = await openMove(page, kind, names.moving);
        await expect(message).toHaveCount(0);
        await group.getByRole("button", { name: "Cancel", exact: true }).click();
        await expect(group).toHaveCount(0);
        await expect(message).toHaveCount(0);
        await expect(main.locator(".folder-table__extra-row")).toHaveCount(0);
        expect(hits, "cancelling sends nothing").toBe(1);

        // Retry: with the failure removed, picking Finance again files the item for real.
        await page.unroute(url, fail);
        group = await openMove(page, kind, names.moving);
        const saved = page.waitForResponse(
          (r) => r.request().method() === "PUT" && r.url().includes(`/${movingId}/folder`),
        );
        await group.getByRole("button", { name: "Finance", exact: true }).click();
        expect((await saved).status()).toBeLessThan(300);
        await expect(itemRow(page, "Finance", names.moving)).toHaveCount(1);
        await expect(itemRow(page, "Raw", names.moving)).toHaveCount(0);
        await expect(message).toHaveCount(0);
        await expect(main.locator(".folder-table__extra-row")).toHaveCount(0);
        await page.reload();
        await expect(itemRow(page, "Finance", names.moving)).toHaveCount(1);
        await expect(itemRow(page, "Raw", names.moving)).toHaveCount(0);
        expect(hits, "the retry bypassed the injected failure").toBe(1);
      });
    });
  }
}
