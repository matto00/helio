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

const CSRF = { "X-Helio-Requested-With": "1" };
const DEV_PORT = process.env.DEV_PORT ?? "5173";
const BASE_URL = `http://localhost:${DEV_PORT}`;
const RUN = Date.now();
const PANEL_TITLE = `HEL1863 revoked panel ${RUN}`;

interface Actor {
  context: BrowserContext;
  id: string;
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

test.describe("HEL-1863 a revoked creator's Output panel", () => {
  test("shows access removed to the owner and a viewer, and unavailable to a share-link holder", async ({
    browser,
  }) => {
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

    // Owner: the panel stays in place, marked, with delete and rebind.
    const ownerPage = await owner.context.newPage();
    await ownerPage.goto(`/dashboards/${dash.id}`);
    await expect(ownerPage.getByText("Access removed")).toBeVisible();
    await expect(
      ownerPage.getByText(/Delete the panel or bind it to another Output\./),
    ).toBeVisible();
    await expect(ownerPage.getByRole("heading", { name: PANEL_TITLE })).toBeVisible();
    // The removed card does not invite a click (there is no detail view): the COMPUTED cursor, not the class.
    await expect(ownerPage.locator("article.panel-grid-card--removed")).toHaveCSS(
      "cursor",
      "default",
    );

    // The centred desktop state, light and dark (evidence for the visual-cohesion gate).
    for (const theme of ["light", "dark"] as const) {
      await ownerPage.evaluate((t) => localStorage.setItem("helio-theme", t), theme);
      await ownerPage.reload();
      await expect(ownerPage.locator("html")).toHaveAttribute("data-theme", theme);
      await expect(ownerPage.getByText("Access removed")).toBeVisible();
      await ownerPage.screenshot({
        path: evidencePath("HEL-1863", `removed-desktop-${theme}.png`),
      });
    }

    // Owner on a phone, in the delete-confirm state: Confirm and Cancel each keep a >= 44px hit region (DESIGN.md §3).
    // Bisected with elementFromPoint down the button's centre line, 0.25px steps.
    await ownerPage.setViewportSize({ width: 390, height: 844 });
    await ownerPage.reload();
    await ownerPage.getByRole("button", { name: "Delete panel" }).click();
    for (const name of [`Delete ${PANEL_TITLE}`, "Cancel"]) {
      const button = ownerPage.getByRole("button", { name, exact: true });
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

    // Viewer: the same state, no actions.
    const viewerPage = await viewer.context.newPage();
    await viewerPage.goto(`/dashboards/${dash.id}`);
    await expect(viewerPage.getByText("Access removed")).toBeVisible();
    await expect(viewerPage.getByText(/Delete the panel/)).toHaveCount(0);
    await expect(
      viewerPage.getByRole("button", { name: `${PANEL_TITLE} panel actions` }),
    ).toHaveCount(0);

    // Share-link holder: generic unavailable, and no data request for the panel.
    const sharePage = await anonymous.newPage();
    const dataRequests: string[] = [];
    sharePage.on("request", (request) => {
      const { pathname } = new URL(request.url());
      if (
        new RegExp(`/panels/${panel.id}/(rows|output-meta|history|provenance|insight)`).test(
          pathname,
        )
      ) {
        dataRequests.push(pathname);
      }
    });
    await sharePage.goto(`/dashboards/${dash.id}/panels?token=${share.token}`);
    // C9: the title only, no body line.
    await expect(sharePage.getByText("Unavailable", { exact: true })).toBeVisible();
    await expect(sharePage.getByText("This panel is unavailable.")).toHaveCount(0);
    await expect(sharePage.getByText(/access/i)).toHaveCount(0);
    // The share view, 1440, light and dark (evidence for the visual-cohesion gate).
    await sharePage.setViewportSize({ width: 1440, height: 900 });
    for (const theme of ["light", "dark"] as const) {
      await sharePage.evaluate((t) => localStorage.setItem("helio-theme", t), theme);
      await sharePage.reload();
      await expect(sharePage.getByText("Unavailable", { exact: true })).toBeVisible();
      await sharePage.screenshot({ path: evidencePath("HEL-1863", `removed-share-${theme}.png`) });
    }
    expect(dataRequests).toEqual([]);
    const after = await anonymous.request.get(
      `/api/dashboards/${dash.id}/panels/${panel.id}/rows`,
      {
        headers: { "X-Share-Token": share.token },
      },
    );
    expect(((await after.json()) as { total: number }).total).toBe(0);
  });
});
