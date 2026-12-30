import { randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import { resolve } from "node:path";

import { expect, type Page } from "@playwright/test";

import { psql } from "./db.cjs";
import { setUserTierForTest } from "./historySeed";

// HEL-2288: seeds, the request recorder and the editor walk shared by the billed-source spec and its CSV control.

export const CSRF = { "X-Helio-Requested-With": "1" };

/** The requests the editor may send for a billed pipeline; BilledSourceEditorReadsSpec holds the server to the same list. */
const SENT: string[] = JSON.parse(
  readFileSync(
    resolve(__dirname, "../../shared-test-fixtures/billed-source-editor/requests.json"),
    "utf8",
  ),
).sent;

const COUNTED = /^\/api\/(pipelines|outputs|data-sources)(\/|$)/;

function matches(template: string, method: string, url: URL): boolean {
  const [templateMethod, rest] = template.split(" ");
  const [path, query = ""] = rest.split("?");
  const pattern = new RegExp(`^${path.replace(/:[a-zA-Z]+/g, "[^/]+")}$`);
  if (method !== templateMethod || !pattern.test(url.pathname)) return false;
  return [...new URLSearchParams(query)].every(([k, v]) => url.searchParams.get(k) === v);
}

/** One line per request: the method and path with every id replaced, plus the query keys that change the meaning. */
function normalise(method: string, url: URL): string {
  const path = url.pathname.replace(/\/[0-9a-f]{8}-[0-9a-f-]{27}(?=\/|$)/gi, "/:id");
  const query = ["load", "definition", "outputId"]
    .filter((k) => url.searchParams.has(k))
    .map((k) => (k === "outputId" ? "outputId" : `${k}=${url.searchParams.get(k)}`));
  return `${method} ${path}${query.length ? `?${query.join("&")}` : ""}`;
}

export interface Recorder {
  /** Request line to how often the page sent it. */
  counts: () => Record<string, number>;
  /** Requests the shared `sent` list does not allow. */
  unlisted: () => string[];
  sampleRequests: () => string[];
  settle: () => Promise<void>;
}

export function record(page: Page): Recorder {
  const seen: { line: string; method: string; url: URL }[] = [];
  let last = Date.now();
  page.on("request", (r) => {
    const url = new URL(r.url());
    // The run streams (the pipeline page's own and the page-wide one) reconnect on their own clock: not part of a count.
    if (!COUNTED.test(url.pathname) || url.pathname.endsWith("/run-events")) return;
    last = Date.now();
    seen.push({ line: normalise(r.method(), url), method: r.method(), url });
  });
  const tally = (lines: string[]) =>
    lines.sort().reduce<Record<string, number>>((all, line) => {
      all[line] = (all[line] ?? 0) + 1;
      return all;
    }, {});
  return {
    counts: () => tally(seen.map((s) => s.line)),
    unlisted: () =>
      seen.filter((s) => !SENT.some((t) => matches(t, s.method, s.url))).map((s) => s.line),
    sampleRequests: () => seen.filter((s) => s.url.pathname.endsWith("/sample")).map((s) => s.line),
    settle: async () => {
      // The quiet period starts now: an action whose request has not left yet must not count as settled.
      last = Date.now();
      await expect.poll(() => Date.now() - last, { timeout: 20_000 }).toBeGreaterThan(1_500);
    },
  };
}

/** Every sample request is answered here, so no source is read, whatever the page asks. */
export async function fulfilSamples(page: Page): Promise<void> {
  await page.route(/\/api\/data-sources\/[^/]+\/sample(\?.*)?$/, (route) =>
    route.fulfill({
      json: {
        rows: Array.from({ length: 5 }, (_, i) => ({ name: `row-${i}`, n: { $int: i } })),
        capturedAt: new Date().toISOString(),
        sourceRowCount: 5,
        truncated: false,
        live: true,
      },
    }),
  );
}

/** HEL-2308: scrolls the phone tab body from top to end in 4px steps and compares every "Read a sample" button, clipped
 *  to what the body shows, with each run pill's 44px hit area. `overlaps` must be 0; the other counts show that the walk
 *  could have found one. */
export async function walkOffersUnderPills(page: Page) {
  return page.locator(".mobile-body").evaluate((body) => {
    const offers = [...body.querySelectorAll(".sample-read__button")];
    const pills = [...document.querySelectorAll(".mobile-actions .mobile-pill")].map((pill) => {
      const r = pill.getBoundingClientRect();
      const middle = (r.top + r.bottom) / 2;
      const half = Math.max(r.height, 44) / 2;
      return { left: r.left, right: r.right, top: middle - half, bottom: middle + half };
    });
    const fullyShown = offers.map(() => false);
    let overlaps = 0;
    let atPillLevel = 0;
    const end = body.scrollHeight - body.clientHeight;
    for (let top = 0; ; top = Math.min(top + 4, end)) {
      body.scrollTop = top;
      const view = body.getBoundingClientRect();
      offers.forEach((offer, i) => {
        const b = offer.getBoundingClientRect();
        if (b.top >= view.top && b.bottom <= view.bottom) fullyShown[i] = true;
        for (const p of pills) {
          if (b.top < p.bottom && b.bottom > p.top) atPillLevel += 1;
          const shownTop = Math.max(b.top, view.top);
          const shownBottom = Math.min(b.bottom, view.bottom);
          const vertical = shownBottom > shownTop && shownTop < p.bottom && shownBottom > p.top;
          if (vertical && b.left < p.right && b.right > p.left) overlaps += 1;
        }
      });
      if (top >= end) break;
    }
    body.scrollTop = 0;
    return {
      offers: offers.length,
      fullyShown: fullyShown.filter(Boolean).length,
      pills: pills.filter((p) => p.right > p.left).length,
      atPillLevel,
      overlaps,
    };
  });
}

async function post<T>(page: Page, url: string, data: unknown): Promise<T> {
  const res = await page.request.post(url, { data, headers: CSRF });
  expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
  return (await res.json()) as T;
}

/** A stored BigQuery source whose credential does not exist: no request about it can reach Google. */
export async function seedBigQuerySource(page: Page, name: string): Promise<string> {
  const me = (await (await page.request.get("/api/auth/me")).json()) as { id: string };
  setUserTierForTest(me.id, "owner");
  const id = randomUUID();
  const config = JSON.stringify({
    projectId: "my-project",
    query: "SELECT name, n FROM ds.t",
    credentialId: randomUUID(),
    clientEmail: "sa@my-project.iam.gserviceaccount.com",
  });
  const schema = JSON.stringify([
    { name: "name", type: "string" },
    { name: "n", type: "integer" },
  ]);
  psql(
    `BEGIN;
SET LOCAL app.current_user_id = '${me.id}';
INSERT INTO data_sources (id, name, source_type, config, inferred_schema, owner_id, created_at, updated_at)
  VALUES ('${id}', '${name}', 'bigquery', '${config}', '${schema}', '${me.id}', now(), now());
COMMIT;`,
    { label: "hel2288", anchorUserId: me.id },
  );
  return id;
}

/** A pipeline over `sourceId` with two limit steps and one Output on the first. */
export async function seedPipeline(page: Page, sourceId: string): Promise<string> {
  const pipeline = await post<{ id: string }>(page, "/api/pipelines", {
    name: "hel2288-pipe",
    roots: [{ sourceId }],
  });
  const steps = `/api/pipelines/${pipeline.id}/steps`;
  const first = await post<{ id: string }>(page, steps, { type: "limit", config: { count: 100 } });
  await post(page, steps, { type: "limit", config: { count: 90 } });
  await post(page, `/api/pipelines/${pipeline.id}/outputs`, {
    nodeStepId: first.id,
    kind: "table",
    name: "shown",
  });
  return pipeline.id;
}

/** Open, select steps, rename, edit, save, undo, add an Output and open the Output editor. It waits for quiet after each
 *  action that could read a source; the recorder keeps every request, so a later wait also catches an earlier one. */
export async function walk(page: Page, pipelineId: string, requests: Recorder): Promise<void> {
  const stepRow = (n: number) => page.getByRole("button", { name: new RegExp(`^Step ${n}:`) });
  await page.goto(`/pipelines/${pipelineId}`);
  await expect(page.getByRole("region", { name: /^Rows after step 1/ })).toBeVisible();
  await requests.settle();

  await stepRow(2).click();
  await requests.settle();
  await stepRow(1).click();

  await page.getByRole("button", { name: "Pipeline actions" }).click();
  await page.getByRole("menuitem", { name: "Rename" }).click();
  const name = page.getByRole("textbox", { name: "Pipeline name" });
  await name.fill("hel2288-renamed");
  // Blur first: the header reflows when the field turns back into a button, which would move "Save" under the click.
  await name.press("Tab");
  await page.getByRole("button", { name: "Save pipeline" }).click();
  await expect(page).toHaveURL(/\/pipelines$/);
  // The URL changes before React commits the list. A Back in that gap never unmounts the editor, so it would not load
  // again and the walk would count one page load short.
  await expect(page.getByRole("region", { name: /^Rows after step/ })).toHaveCount(0);
  await page.goBack();
  await expect(page.getByRole("region", { name: /^Rows after step 1/ })).toBeVisible();
  await requests.settle();

  await stepRow(1).click();
  await expect(page.getByRole("heading", { name: /^Step 1 / })).toBeVisible();
  await page.locator("#limit-count-input").fill("50");
  await requests.settle();
  // The desktop editor's only way to save a draft; the run it asks for is a read the user requested.
  // The page opens the run stream just before it sends the save. A fast run can finish before the stream is connected, and
  // then one of the two run-history reads never happens. The save is held until the stream has answered.
  const streaming = page.waitForResponse(/\/api\/pipelines\/[^/]+\/run-events(\?|$)/);
  await page.route(/\/draft\/save$/, async (route) => {
    await streaming;
    await route.continue();
  });
  await page.getByRole("button", { name: "Save and run" }).click();
  await requests.settle();
  await page.unroute(/\/draft\/save$/);
  await page.getByRole("button", { name: "Undo" }).click();
  await requests.settle();

  await page.getByRole("button", { name: "New output" }).click();
  const editor = page.getByRole("dialog");
  await editor.locator("#output-name").fill("added");
  // By keyboard: the "Saved." toast can cover the footer button.
  await editor.getByRole("button", { name: "Save", exact: true }).press("Enter");
  await expect(editor).toBeHidden();

  await page.getByRole("button", { name: "Open shown output" }).click();
  await expect(editor).toBeVisible();
  await requests.settle();
  await editor.getByRole("button", { name: "Cancel" }).click();
  await requests.settle();
}
