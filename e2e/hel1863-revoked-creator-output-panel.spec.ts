import {
  expect,
  test,
  type APIRequestContext,
  type Browser,
  type BrowserContext,
} from "@playwright/test";

import { currentUserId, registerUser } from "./support/auth";
import { evidencePath } from "./support/evidencePath";

// HEL-1863 -- an editor's Output panel stops serving data the moment the dashboard owner revokes the editor.
//   Editor B puts a panel bound to B's OWN Output on owner A's dashboard; A revokes B through the real grant route.
//   The owner and a viewer grantee then see "Access removed" in place (the viewer with no actions), and a share-link holder
//   sees the generic "unavailable" panel; the share view never requests the panel's rows, meta or history.
// Users are registered over the API and deleted by exact id in the run's global teardown.
//
// HEL-2013 -- one 30 s test used to cover the seed, three audiences, both themes and a phone probe; it took 21.5-26.5 s on a
//   green CI leg and timed out 5 times. Measured (evidence-baseline-timeline.txt): the seed is ~6 % of it, eight full page
//   boots are ~85 %. Now a serial describe seeds ONCE in beforeAll (its own timeout slot), and each audience is its own test
//   with its own budget and its own pages (a page per test: no state coupled between audiences). The describe is serial, not
//   merely single-worker, so a failed test skips the rest instead of a fresh worker re-running the seed.

const CSRF = { "X-Helio-Requested-With": "1" };
const DEV_PORT = process.env.DEV_PORT ?? "5173";
const BASE_URL = `http://localhost:${DEV_PORT}`;
const RUN = Date.now();
const PANEL_TITLE = `HEL1863 revoked panel ${RUN}`;
// The seed's pipeline-run poll is bounded at 30 s; the hook slot is that plus headroom for the ~1.6 s of API calls, so a slow
// run fails with the poll's own named message instead of the generic hook timeout (measured seed: 1.2-1.6 s).
const SEED_TIMEOUT_MS = 45_000;

interface Actor {
  context: BrowserContext;
  id: string;
}

interface Fixture {
  owner: Actor;
  viewer: Actor;
  anonymous: BrowserContext;
  dashboardId: string;
  panelId: string;
  shareToken: string;
}

async function newActor(browser: Browser, label: string): Promise<Actor> {
  const context = await browser.newContext({ baseURL: BASE_URL });
  await registerUser(context.request, { prefix: "hel1863", label, displayName: "HEL1863" });
  return { context, id: await currentUserId(context.request) };
}

async function postJson<T>(
  request: APIRequestContext,
  url: string,
  data: unknown,
  status: number,
): Promise<T> {
  const res = await request.post(url, { data, headers: CSRF });
  expect(res.status(), `${url}: ${await res.text()}`).toBe(status);
  return (await res.json()) as T;
}

/** Registers the three users, builds the editor's Output + panel on the owner's dashboard, then revokes the editor. */
async function seed(browser: Browser): Promise<Fixture> {
  const owner = await newActor(browser, "owner");
  const editor = await newActor(browser, "editor");
  const viewer = await newActor(browser, "viewer");
  const anonymous = await browser.newContext({ baseURL: BASE_URL });

  const dash = await postJson<{ id: string }>(
    owner.context.request,
    "/api/dashboards",
    { name: `HEL1863 board ${RUN}` },
    201,
  );
  for (const [actor, role] of [
    [editor, "editor"],
    [viewer, "viewer"],
  ] as const) {
    await postJson(
      owner.context.request,
      `/api/dashboards/${dash.id}/permissions`,
      { granteeId: actor.id, role },
      201,
    );
  }

  // The editor's own source -> pipeline -> Output, with rows, and a panel on the owner's dashboard bound to it.
  const eapi = editor.context.request;
  const source = await postJson<{ id: string }>(
    eapi,
    "/api/data-sources",
    {
      name: `HEL1863 source ${RUN}`,
      type: "static",
      columns: [{ name: "region", type: "string", required: true }],
      rows: [["East"]],
    },
    201,
  );
  const pipeline = await postJson<{ id: string }>(
    eapi,
    "/api/pipelines",
    { name: "HEL1863 pipeline", roots: [{ sourceId: source.id }] },
    201,
  );
  const output = await postJson<{ id: string }>(
    eapi,
    `/api/pipelines/${pipeline.id}/outputs`,
    { kind: "table", name: "HEL1863 table", config: {} },
    201,
  );
  const run = await eapi.post(`/api/pipelines/${pipeline.id}/run`, { data: {}, headers: CSRF });
  expect(run.status(), await run.text()).toBeLessThan(300);
  await expect
    .poll(
      async () => {
        const rows = await eapi.get(`/api/outputs/${output.id}/rows`);
        return rows.status() === 200 ? ((await rows.json()) as { total: number }).total : -1;
      },
      { timeout: 30_000 },
    )
    .toBe(1);
  const panel = await postJson<{ id: string }>(
    eapi,
    "/api/panels",
    { dashboardId: dash.id, title: PANEL_TITLE, type: "output", config: { outputId: output.id } },
    201,
  );
  const share = await postJson<{ token: string }>(
    owner.context.request,
    `/api/dashboards/${dash.id}/share-tokens`,
    {},
    201,
  );

  // While the editor still has standing, the share view serves the panel's rows.
  const live = await anonymous.request.get(`/api/dashboards/${dash.id}/panels/${panel.id}/rows`, {
    headers: { "X-Share-Token": share.token },
  });
  expect(live.status()).toBe(200);
  expect(((await live.json()) as { total: number }).total).toBe(1);

  // The owner revokes the editor through the real grant route.
  const revoked = await owner.context.request.delete(
    `/api/dashboards/${dash.id}/permissions/${editor.id}`,
    { headers: CSRF },
  );
  expect(revoked.status(), await revoked.text()).toBeLessThan(300);

  await editor.context.close();
  return {
    owner,
    viewer,
    anonymous,
    dashboardId: dash.id,
    panelId: panel.id,
    shareToken: share.token,
  };
}

test.describe("HEL-1863 a revoked creator's Output panel", () => {
  test.describe.configure({ mode: "serial" });

  let fx: Fixture;

  test.beforeAll(async ({ browser }) => {
    test.setTimeout(SEED_TIMEOUT_MS);
    fx = await seed(browser);
  });

  test.afterAll(async () => {
    await fx?.owner.context.close();
    await fx?.viewer.context.close();
    await fx?.anonymous.close();
  });

  test("shows the owner the panel marked Access removed, with its actions, in both themes", async () => {
    const page = await fx.owner.context.newPage();
    await page.goto(`/dashboards/${fx.dashboardId}`);
    await expect(page.getByText("Access removed")).toBeVisible();
    await expect(page.getByText(/Delete the panel or bind it to another Output\./)).toBeVisible();
    await expect(page.getByRole("heading", { name: PANEL_TITLE })).toBeVisible();
    // The removed card does not invite a click (there is no detail view): the COMPUTED cursor, not the class.
    await expect(page.locator("article.panel-grid-card--removed")).toHaveCSS("cursor", "default");

    // The centred desktop state, light and dark (evidence for the visual-cohesion gate). The reload is what applies the
    // stored theme at boot, so each screenshot captures a fresh boot in that theme.
    for (const theme of ["light", "dark"] as const) {
      await page.evaluate((t) => localStorage.setItem("helio-theme", t), theme);
      await page.reload();
      await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
      await expect(page.getByText("Access removed")).toBeVisible();
      await page.screenshot({ path: evidencePath("HEL-1863", `removed-desktop-${theme}.png`) });
    }
  });

  test("keeps the owner's phone delete-confirm Confirm and Cancel hit regions at 44px", async () => {
    // Owner on a phone, in the delete-confirm state: Confirm and Cancel each keep a >= 44px hit region (DESIGN.md §3).
    // Bisected with elementFromPoint down the button's centre line, 0.25px steps.
    const page = await fx.owner.context.newPage();
    await page.setViewportSize({ width: 390, height: 844 });
    // The prior test ended in dark; boot the phone state in dark too, as the single test did.
    await page.addInitScript(() => localStorage.setItem("helio-theme", "dark"));
    await page.goto(`/dashboards/${fx.dashboardId}`);
    await page.getByRole("button", { name: "Delete panel" }).click();
    for (const name of [`Delete ${PANEL_TITLE}`, "Cancel"]) {
      const button = page.getByRole("button", { name, exact: true });
      await button.scrollIntoViewIfNeeded();
      const hit = await button.evaluate((el) => {
        const r = el.getBoundingClientRect();
        const x = r.left + r.width / 2;
        let first = Infinity;
        let last = -Infinity;
        for (let y = r.top - 40; y <= r.bottom + 40; y += 0.25) {
          const hitEl = document.elementFromPoint(x, y);
          if (hitEl && (hitEl === el || el.contains(hitEl))) {
            first = Math.min(first, y);
            last = Math.max(last, y);
          }
        }
        return { painted: r.height, region: last - first };
      });
      console.log(
        `[HEL-1863 phone confirm] ${name}: painted=${hit.painted}px hit region=${hit.region}px`,
      );
      expect(hit.region).toBeGreaterThanOrEqual(43.75);
    }
  });

  test("shows a viewer the same Access removed state with no actions", async () => {
    const page = await fx.viewer.context.newPage();
    await page.goto(`/dashboards/${fx.dashboardId}`);
    await expect(page.getByText("Access removed")).toBeVisible();
    await expect(page.getByText(/Delete the panel/)).toHaveCount(0);
    await expect(page.getByRole("button", { name: `${PANEL_TITLE} panel actions` })).toHaveCount(0);
  });

  test("shows a share-link holder only Unavailable, in both themes, and never requests the panel's data", async () => {
    const page = await fx.anonymous.newPage();
    // The listener is attached before the first goto and stays across both theme reloads.
    const dataRequests: string[] = [];
    page.on("request", (request) => {
      const { pathname } = new URL(request.url());
      if (
        new RegExp(`/panels/${fx.panelId}/(rows|output-meta|history|provenance|insight)`).test(
          pathname,
        )
      ) {
        dataRequests.push(pathname);
      }
    });
    await page.goto(`/dashboards/${fx.dashboardId}/panels?token=${fx.shareToken}`);
    // C9: the title only, no body line.
    await expect(page.getByText("Unavailable", { exact: true })).toBeVisible();
    await expect(page.getByText("This panel is unavailable.")).toHaveCount(0);
    await expect(page.getByText(/access/i)).toHaveCount(0);
    // The share view, 1440, light and dark (evidence for the visual-cohesion gate).
    await page.setViewportSize({ width: 1440, height: 900 });
    for (const theme of ["light", "dark"] as const) {
      await page.evaluate((t) => localStorage.setItem("helio-theme", t), theme);
      await page.reload();
      await expect(page.getByText("Unavailable", { exact: true })).toBeVisible();
      await page.screenshot({ path: evidencePath("HEL-1863", `removed-share-${theme}.png`) });
    }
    expect(dataRequests).toEqual([]);
    const after = await fx.anonymous.request.get(
      `/api/dashboards/${fx.dashboardId}/panels/${fx.panelId}/rows`,
      { headers: { "X-Share-Token": fx.shareToken } },
    );
    expect(((await after.json()) as { total: number }).total).toBe(0);
  });
});
