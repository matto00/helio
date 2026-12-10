import { expect, test, type Page } from "@playwright/test";

import { evidencePath } from "./support/evidencePath";
import {
  CSRF,
  BASE_URL,
  TEXT_TITLE,
  OUTPUT_TITLE,
  SHARED_NAME,
  OWN_NAME,
  SWITCH_SHARED_NAME,
  SWITCH_OWN_NAME,
  EDITOR_SOURCE,
  type Actor,
  newActor,
  postJson,
  watchNetwork,
  expectInvariant,
  panelTitle,
  notFoundOf,
  tableCell,
  panelMenuItems,
} from "./support/hel1773-viewer-grantee-dashboard";

// HEL-1773 -- a dashboard GRANTEE (named editor or viewer) opens a shared dashboard in the signed-in app.
//   Stage 1 (206a72d00) proved the claim: `GET /api/dashboards` was owner-only, so `DashboardRoute` showed "Dashboard not
//   found". Child 1 lists the shared dashboards ("Shared" marker), opens them, hides the editing a role does not allow,
//   and reads a non-owned dashboard's panels ONLY through the per-panel routes: the grants here are dashboard-only (no
//   pipeline grant), which the Output and pipeline routes refuse in production (RLS; dev's superuser hides it), so the
//   invariant is on the REQUESTS: while a non-owner views, opens a panel and (editor) edits one, no request goes to
//   /api/outputs or /api/pipelines, no /api response is an error, and nothing is logged as a console error.
// The grants go through the real `POST /api/dashboards/:id/permissions` with an explicit granteeId (an omitted one
// writes a PUBLIC grant and would void the test). Users are registered over the API and deleted by exact id in the
// run's global teardown.

let owner: Actor;
let viewer: Actor;
let editor: Actor;
let stranger: Actor;
let dashboardId: string;
let outputPanelId: string;
// eslint-disable-next-line @typescript-eslint/no-unused-vars -- assigned by the seed hook repeated in every part; only another part reads it
let textPanelId: string;
let viewerOwnDashboardId: string;
// eslint-disable-next-line @typescript-eslint/no-unused-vars -- assigned by the seed hook repeated in every part; only another part reads it
let switchSharedId: string;
let grants: {
  viewer: { granteeId: string | null; role: string };
  editor: { granteeId: string | null; role: string };
};

// Every test is red-able on its own, but the file seeds once: a failing test restarts the worker and re-seeds.
test.describe("HEL-1773 dashboard grantees open a shared dashboard", () => {
  test.beforeAll(async ({ browser }) => {
    owner = await newActor(browser, "owner");
    viewer = await newActor(browser, "viewer");
    editor = await newActor(browser, "editor");
    stranger = await newActor(browser, "stranger");
    const api = owner.context.request;

    const source = await postJson<{ id: string }>(
      api,
      "/api/data-sources",
      {
        name: "HEL1773 source",
        type: "static",
        columns: [
          { name: "region", type: "string", required: true },
          { name: "revenue", type: "integer", required: true },
        ],
        rows: [
          ["East", 100],
          ["West", 150],
        ],
      },
      201,
    );
    const pipeline = await postJson<{ id: string }>(
      api,
      "/api/pipelines",
      { name: "HEL1773 pipeline", roots: [{ sourceId: source.id }] },
      201,
    );
    const output = await postJson<{ id: string }>(
      api,
      `/api/pipelines/${pipeline.id}/outputs`,
      { kind: "table", name: "HEL1773 table", config: {} },
      201,
    );
    const run = await api.post(`/api/pipelines/${pipeline.id}/run`, { data: {}, headers: CSRF });
    expect(run.status(), await run.text()).toBeLessThan(300);
    // The run may finish after the response: wait until the Output has rows before anyone looks.
    await expect
      .poll(
        async () => {
          const rows = await api.get(`/api/outputs/${output.id}/rows`);
          return rows.status() === 200 ? ((await rows.json()) as { total: number }).total : -1;
        },
        { timeout: 30_000 },
      )
      .toBe(2);
    const dash = await postJson<{ id: string }>(api, "/api/dashboards", { name: SHARED_NAME }, 201);
    dashboardId = dash.id;
    const textPanel = await postJson<{ id: string }>(
      api,
      "/api/panels",
      {
        dashboardId,
        title: TEXT_TITLE,
        type: "markdown",
        config: { content: "HEL1773 body text" },
      },
      201,
    );
    textPanelId = textPanel.id;
    const outputPanel = await postJson<{ id: string }>(
      api,
      "/api/panels",
      { dashboardId, title: OUTPUT_TITLE, type: "output", config: { outputId: output.id } },
      201,
    );
    outputPanelId = outputPanel.id;
    // The REAL grant route, with an explicit granteeId (omitted/null = a PUBLIC grant), dashboard-only (no pipeline grant).
    grants = {
      viewer: await postJson(
        api,
        `/api/dashboards/${dashboardId}/permissions`,
        { granteeId: viewer.id, role: "viewer" },
        201,
      ),
      editor: await postJson(
        api,
        `/api/dashboards/${dashboardId}/permissions`,
        { granteeId: editor.id, role: "editor" },
        201,
      ),
    };
    // The viewer owns one older dashboard; the shared one is touched AFTER it, so it is the newer of the two.
    const own = await postJson<{ id: string }>(
      viewer.context.request,
      "/api/dashboards",
      { name: OWN_NAME },
      201,
    );
    viewerOwnDashboardId = own.id;
    const touched = await api.patch(`/api/dashboards/${dashboardId}`, {
      data: { name: SHARED_NAME },
      headers: CSRF,
    });
    expect(touched.status()).toBe(200);

    // The cycle-2 scenario: the EDITOR owns an Output (its own source and pipeline) that is bound on a dashboard shared with
    // them AND on a dashboard they own.
    const eapi = editor.context.request;
    const esource = await postJson<{ id: string }>(
      eapi,
      "/api/data-sources",
      {
        name: EDITOR_SOURCE,
        type: "static",
        columns: [{ name: "region", type: "string", required: true }],
        rows: [["East"]],
      },
      201,
    );
    const epipeline = await postJson<{ id: string }>(
      eapi,
      "/api/pipelines",
      { name: "HEL1773 editor pipeline", roots: [{ sourceId: esource.id }] },
      201,
    );
    const eoutput = await postJson<{ id: string }>(
      eapi,
      `/api/pipelines/${epipeline.id}/outputs`,
      { kind: "table", name: "HEL1773 editor table", config: {} },
      201,
    );
    const erun = await eapi.post(`/api/pipelines/${epipeline.id}/run`, { data: {}, headers: CSRF });
    expect(erun.status(), await erun.text()).toBeLessThan(300);
    await expect
      .poll(
        async () => {
          const rows = await eapi.get(`/api/outputs/${eoutput.id}/rows`);
          return rows.status() === 200 ? ((await rows.json()) as { total: number }).total : -1;
        },
        { timeout: 30_000 },
      )
      .toBe(1);
    const sharedSwitch = await postJson<{ id: string }>(
      api,
      "/api/dashboards",
      { name: SWITCH_SHARED_NAME },
      201,
    );
    await postJson(
      api,
      `/api/dashboards/${sharedSwitch.id}/permissions`,
      { granteeId: editor.id, role: "editor" },
      201,
    );
    await postJson(
      eapi,
      "/api/panels",
      {
        dashboardId: sharedSwitch.id,
        title: "Switch shared panel",
        type: "output",
        config: { outputId: eoutput.id },
      },
      201,
    );
    const ownSwitch = await postJson<{ id: string }>(
      eapi,
      "/api/dashboards",
      { name: SWITCH_OWN_NAME },
      201,
    );
    await postJson(
      eapi,
      "/api/panels",
      {
        dashboardId: ownSwitch.id,
        title: "Switch own panel",
        type: "output",
        config: { outputId: eoutput.id },
      },
      201,
    );
    switchSharedId = sharedSwitch.id;
  });

  test.afterAll(async () => {
    for (const a of [owner, viewer, editor, stranger]) await a?.context.close();
  });

  /** Opens the shared dashboard and waits until the text panel and the Output panel's rows are showing. */
  async function openShared(actor: Actor): Promise<void> {
    await actor.page.goto(`/dashboards/${dashboardId}`);
    await expect(panelTitle(actor.page, TEXT_TITLE).or(notFoundOf(actor.page))).toBeVisible();
    await expect(notFoundOf(actor.page)).toHaveCount(0);
    await expect(panelTitle(actor.page, OUTPUT_TITLE)).toBeVisible();
    await expect(tableCell(actor.page, "East")).toBeVisible();
    await expect(tableCell(actor.page, "West")).toBeVisible();
  }

  async function expectNoEditingControls(page: Page): Promise<void> {
    for (const name of [
      "Edit layout",
      "Add panel",
      "Customize dashboard appearance",
      "Share dashboard",
    ]) {
      await expect(page.getByRole("button", { name }), `button "${name}"`).toHaveCount(0);
    }
    // HEL-1781: Ask is offered to every reader of the dashboard (the pin is the server's call), so it is no longer here.
    // The kebab holds only edit/owner items for these roles (Refine with AI, Share), so a viewer has none at this width.
    await expect(page.getByRole("button", { name: "Dashboard actions" })).toHaveCount(0);
    // HEL-2032: the dashboard view's toolbar has no conversation button (it was the viewer's only kebab item at narrow widths).
    await expect(page.getByRole("button", { name: "Open assistant" })).toHaveCount(0);
  }

  test("viewer grantee: signing in lands on their own dashboard, not a newer shared one", async () => {
    await viewer.page.goto("/dashboards");
    const active = viewer.page.locator('button.dashboard-list__button[aria-pressed="true"]');
    await expect(active).toHaveCount(1);
    await expect(active).toHaveAttribute("aria-label", OWN_NAME);
    expect(viewerOwnDashboardId).toBeTruthy();
  });

  test("viewer grantee opens the shared dashboard read-only, through per-panel routes only", async ({
    browserName: _browserName,
  }, testInfo) => {
    // Asserted preconditions: the grant is real, targeted and live on the server.
    expect(grants.viewer.granteeId).toBe(viewer.id);
    expect(grants.viewer.role).toBe("viewer");
    const panels = await viewer.context.request.get(`/api/dashboards/${dashboardId}/panels`);
    expect(panels.status(), "viewer GET /api/dashboards/:id/panels").toBe(200);
    expect(await panels.text()).toContain(TEXT_TITLE);

    // The list: the shared dashboard is in it, with the viewer's role.
    const list = await viewer.context.request.get("/api/dashboards?include=shared");
    expect(list.status()).toBe(200);
    const shared = ((await list.json()) as { items: { id: string; accessRole?: string }[] }).items;
    expect(shared.find((d) => d.id === dashboardId)?.accessRole).toBe("viewer");

    const watch = watchNetwork(viewer.page);
    await openShared(viewer); // positive anchor first: the Output panel's rows are on screen
    await viewer.page.screenshot({ path: evidencePath("HEL-1773", "viewer-dashboard.png") });
    testInfo.annotations.push({ type: "viewer-list", description: `includes=${shared.length}` });

    // The "Shared" marker in the sidebar list: on the shared dashboard, not on the viewer's own one.
    const sharedRow = viewer.page.getByRole("button", { name: `${SHARED_NAME} (Shared)` });
    await expect(sharedRow).toBeVisible();
    await expect(sharedRow.locator(".dashboard-list__shared-badge")).toHaveText("Shared");
    await expect(viewer.page.getByRole("button", { name: OWN_NAME, exact: true })).toBeVisible();
    await expect(
      viewer.page
        .getByRole("button", { name: OWN_NAME, exact: true })
        .locator(".dashboard-list__shared-badge"),
    ).toHaveCount(0);

    // The meta row states the panel count and (HEL-1786) the refresh and source facts, which come from the dashboard
    // panel-status route, not the Output and pipeline routes the invariant below forbids.
    const facts = viewer.page.locator(".dashboard-meta-row__facts");
    await expect(facts).toContainText("2 panels");
    await expect(facts.locator(".dashboard-meta-row__refresh")).toHaveText(/refreshed/);
    await expect(facts).toContainText("HEL1773 source");

    // No editing affordance of any kind.
    await expectNoEditingControls(viewer.page);
    // HEL-2031: asking is the panel's, offered to a viewer after the read-only items.
    expect(await panelMenuItems(viewer.page, OUTPUT_TITLE)).toEqual([
      "View details",
      "Ask about this panel",
    ]);
    await expect(viewer.page.getByRole("button", { name: "Ask about this dashboard" })).toHaveCount(
      0,
    );
    await expect(
      viewer.page.getByRole("button", { name: `Move ${OUTPUT_TITLE} panel` }),
    ).toHaveCount(0);
    await expect(viewer.page.getByRole("button", { name: `${SHARED_NAME} actions` })).toHaveCount(
      0,
    );

    // Opening a panel's detail view shows its rows from the already-loaded per-panel read: no Edit, no Output link.
    await viewer.page.locator(`article[data-panel-id="${outputPanelId}"]`).click({
      position: { x: 20, y: 60 },
    });
    const dialog = viewer.page.getByRole("dialog");
    await expect(dialog).toBeVisible();
    await expect(tableCell(dialog, "East")).toBeVisible();
    await expect(dialog.getByRole("button", { name: "Edit panel" })).toHaveCount(0);
    await viewer.page.keyboard.press("e");
    await expect(dialog.getByLabel("Panel title")).toHaveCount(0);
    await expect(dialog.getByRole("link", { name: /output|pipeline/i })).toHaveCount(0);
    await viewer.page.screenshot({ path: evidencePath("HEL-1773", "viewer-panel-detail.png") });
    await viewer.page.keyboard.press("Escape");
    await expect(dialog).toHaveCount(0);

    // The list itself and the whole window above: no Output route, no error response, no console error.
    await expect(viewer.page.getByText("Not found")).toHaveCount(0);
    expectInvariant(watch.stop());
  });

  test("viewer grantee: Home lists the shared dashboard with the Shared marker", async () => {
    await viewer.page.goto("/home");
    const card = viewer.page.locator(".home-card", { hasText: SHARED_NAME });
    await expect(card).toBeVisible();
    await expect(card.locator(".home-card__shared")).toContainText("Shared");
    await expect(
      viewer.page.locator(".home-card", { hasText: OWN_NAME }).locator(".home-card__shared"),
    ).toHaveCount(0);
  });

  test("viewer grantee opens the shared dashboard on a phone", async () => {
    const context = await viewer.context.browser()!.newContext({
      baseURL: BASE_URL,
      viewport: { width: 390, height: 844 },
      storageState: await viewer.context.storageState(),
    });
    const page = await context.newPage();
    try {
      const watch = watchNetwork(page);
      await page.goto(`/dashboards/${dashboardId}`);
      await expect(notFoundOf(page)).toHaveCount(0);
      await expect(page.getByText(OUTPUT_TITLE)).toBeVisible();
      await expect(tableCell(page, "East")).toBeVisible();
      await expect(page.getByRole("button", { name: `${SHARED_NAME} (Shared)` })).toBeVisible();
      await page.screenshot({ path: evidencePath("HEL-1773", "viewer-phone.png") });
      expectInvariant(watch.stop());
    } finally {
      await context.close();
    }
  });
});
