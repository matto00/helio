import { expect, test, type Page } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { cells } from "./support/nightly";
import { CSRF, file, post, seedFolder, seedPipeline, seedSource } from "./support/resourceFolders";

// HEL-2078 -- the phone changes must leave 1280 px with a fine pointer alone: the same folder header boxes on the three
// overview tables and the side lists, and the same folder API requests on /dashboards and /pipelines (the phone sheet's
// folder data is requested only at phone width). Screenshots go to e2e-evidence/HEL-2078 named by HEL2078_EVIDENCE_TAG
// (before/after); boxes are logged as `M|...` and the folder requests as `R|...`.
test.describe.configure({ mode: "parallel" });

const AUTH = { prefix: "hel2078d", displayName: "HEL-2078 desktop" } as const;
const TAG = process.env.HEL2078_EVIDENCE_TAG ?? "after";

/** The folder requests the app makes on `/dashboards` and `/pipelines` at 1280 px with one folder of each kind (the
 *  baseline measured on main before this change; the list is sorted and de-duplicated). */
const EXPECTED_FOLDER_REQUESTS: Record<string, string[]> = {
  "/dashboards": ["GET /api/dashboard-folders"],
  "/pipelines": ["GET /api/pipeline-folders"],
};

/** [header x, y, width, height, menu x, width, height] at 1280 x 900 with a fine pointer, measured on main (b0c27d808)
 *  before this change, the same in both themes. HEL-2107: the pipelines and connectors headers' y is 107, not 103: their
 *  folder header row now has the sources row's vertical padding (`--density-row-pad-y`, 8 px), so the 28 px controls sit
 *  4 px lower inside a 4 px taller row; every x, width and height is unchanged. */
const BASELINE_BOXES: Record<string, number[]> = {
  sources: [336, 107, 912, 28, 1220, 28, 28],
  pipelines: [340, 107, 904, 28, 1216, 28, 28],
  connectors: [92, 107, 1152, 28, 1216, 28, 28],
  "dashboards-side": [68, 147, 223, 28, 263, 28, 28],
  "pipelines-side": [68, 147, 223, 28, 263, 28, 28],
  "sources-side": [68, 147, 223, 28, 263, 28, 28],
};

function trackFolderRequests(page: Page): () => string[] {
  const seen = new Set<string>();
  page.on("request", (req) => {
    const url = new URL(req.url());
    if (url.pathname.includes("-folders")) seen.add(`${req.method()} ${url.pathname}`);
  });
  return () => [...seen].sort();
}

/** Seeds one folder of every kind the surfaces below show, each holding one item. Returns the ids the routes need. */
async function seedAll(page: Page) {
  const board = await post<{ id: string }>(page.request, "/api/dashboards", { name: "Board one" });
  const boardFolder = await post<{ id: string }>(page.request, "/api/dashboard-folders", {
    name: "Boards",
  });
  const filed = await page.request.put(`/api/dashboards/${board.id}/folder`, {
    data: { folderId: boardFolder.id },
    headers: CSRF,
  });
  expect(filed.status()).toBe(204);
  const source = await seedSource(page.request, "Orders source");
  const spare = await seedSource(page.request, "Spare source");
  const rawFolder = await seedFolder(page.request, "source", "Raw data");
  await file(page.request, "data-sources", source, rawFolder);
  const pipeline = await seedPipeline(page.request, "Revenue pipeline", source);
  await seedPipeline(page.request, "Ops pipeline", spare);
  const finance = await seedFolder(page.request, "pipeline", "Finance");
  await file(page.request, "pipelines", pipeline, finance);
  const conn = await post<{ id: string }>(page.request, "/api/connectors", {
    name: "Stripe conn",
    kind: "rest_api",
    baseUrl: "https://stripe.invalid",
    credential: "",
    config: { authType: "none" },
  });
  await post(page.request, "/api/connectors", {
    name: "Github conn",
    kind: "rest_api",
    baseUrl: "https://github.invalid",
    credential: "",
    config: { authType: "none" },
  });
  const payments = await seedFolder(page.request, "connector", "Payments");
  await file(page.request, "connectors", conn.id, payments);
  return { pipeline, source };
}

type Ids = { pipeline: string; source: string };
const SURFACES: readonly (readonly [string, (ids: Ids) => string, string, string])[] = [
  ["sources", () => "/sources", "Raw data", "main"],
  ["pipelines", () => "/pipelines", "Finance", "main"],
  ["connectors", () => "/connectors", "Payments", "main"],
  ["dashboards-side", () => "/dashboards", "Boards", "aside.context-list"],
  ["pipelines-side", (ids) => `/pipelines/${ids.pipeline}`, "Finance", "aside.context-list"],
  ["sources-side", (ids) => `/sources/${ids.source}`, "Raw data", "aside.context-list"],
];

// One test per surface and per fresh-page request check, each with its own user: a single test that seeded everything and
// walked eight navigations ran past Playwright's 30 s default on a CI runner (shard e2e 7), so each unit stays short and
// carries headroom.
test.describe.configure({ timeout: 60_000 });

// Boxes and request lists, no colour: one theme.
// sweep: the other theme runs nightly
for (const theme of cells(["light"], ["dark"])) {
  for (const [name, url, folder, scope] of SURFACES) {
    test(
      `1280 px folder header and menu boxes, ${name}, ${theme}`,
      { tag: "@nightly" },
      async ({ page, request }) => {
        await page.setViewportSize({ width: 1280, height: 900 });
        await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
        await registerAndLogin(page, request, {
          ...AUTH,
          label: `d-${name}-${theme}`,
          isolate: true,
        });
        const ids = await seedAll(page);

        await page.goto(url(ids));
        const trigger = page
          .locator(scope)
          .getByRole("button", { name: `${folder} folder actions` });
        await expect(trigger).toBeVisible();
        const header = trigger.locator("xpath=ancestor::div[contains(@class,'folder-header')][1]");
        const h = await header.boundingBox();
        const t = await trigger.boundingBox();
        console.log(
          `M|${theme}|${name}|header x=${h!.x} y=${h!.y} w=${h!.width} h=${h!.height}|trigger x=${t!.x} w=${t!.width} h=${t!.height}`,
        );
        // The boxes measured on main before this change: the pinned header renders exactly as it did.
        expect(
          [h!.x, h!.y, h!.width, h!.height, t!.x, t!.width, t!.height],
          `${name} header and menu boxes`,
        ).toEqual(BASELINE_BOXES[name]);
        await page.screenshot({
          path: evidencePath("HEL-2078", `${TAG}-1280-${name}-${theme}.png`),
        });
      },
    );
  }

  for (const url of Object.keys(EXPECTED_FOLDER_REQUESTS)) {
    test(
      `1280 px folder requests on a fresh ${url}, ${theme}`,
      { tag: "@nightly" },
      async ({ page, request }) => {
        await page.setViewportSize({ width: 1280, height: 900 });
        await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
        await registerAndLogin(page, request, {
          ...AUTH,
          label: `r${url.slice(1, 4)}-${theme}`,
          isolate: true,
        });
        await seedAll(page);

        const fresh = await page.context().newPage();
        const freshRequests = trackFolderRequests(fresh);
        await fresh.goto(url);
        await expect(fresh.getByRole("button", { name: /folder actions/ }).first()).toBeVisible();
        await fresh.waitForLoadState("networkidle");
        const got = freshRequests();
        console.log(`R|${theme}|${url}|${got.join(", ")}`);
        expect(got).toEqual(EXPECTED_FOLDER_REQUESTS[url]);
        await fresh.close();
      },
    );
  }
}
