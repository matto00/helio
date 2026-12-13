import { type APIRequestContext, expect, type Locator, type Page } from "@playwright/test";
import { gotoAndAwaitAppBoot } from "../appBootWait";
import { isolateLivePage } from "../isolateLivePage";
import { currentUserId, registerUser } from "../auth";
import { seedPipelineRuns } from "../homeSeed";
import { assertTypeStyleActive, seedTypeStyle, typeStyleUnderTest } from "../typeStyle";
import {
  AUTH,
  CONNECTOR_NAME,
  CSRF_HEADER,
  DASH_NAME,
  PIPELINE_NAME,
  SECOND_DASH_NAME,
  SOURCE_NAME,
  type Theme,
} from "./constants";
import { DOC_ID_ATTR } from "./backdrop";

export async function newCell(
  page: Page,
  request: APIRequestContext,
  theme: Theme,
  options: {
    seedHomeActivity?: boolean;
    /** HEL-1805: seed one offline connector so `/connectors` renders its row, actions trigger and "Test connection". */
    seedConnector?: boolean;
    /** HEL-1649: narrow cells only -- a second, newer dashboard so DASH_NAME is the NON-active phone chip. */
    secondDashboard?: boolean;
  } = {},
) {
  // HEL-1330: idle the page on about:blank before any API seeding. A fresh page already is, and the
  // seed below runs before this cell's first app `goto`; stating it keeps a future earlier `goto`
  // from reintroducing the seed-while-`/home`-is-live race (HEL-1289). The theme stays an
  // `addInitScript`, never an `evaluate`: there is no live app page to evaluate on (C3).
  await isolateLivePage(page);
  const client = await page.context().newCDPSession(page);
  await client.send("DOM.enable");
  await client.send("CSS.enable");

  // HEL-1288 cycle 4: seeding is API-only (register, dashboard, source, pipeline, step), replacing
  // three UI clicks per cell. Each
  // cell still has its own fresh user and data; the per-view population lines must equal main's.
  const creds = await registerUser(request, { ...AUTH, label: "guard" });
  const dashRes = await request.post("/api/dashboards", {
    data: { name: DASH_NAME },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(dashRes.status()).toBe(201);
  if (options.secondDashboard === true) {
    const second = await request.post("/api/dashboards", {
      data: { name: SECOND_DASH_NAME },
      headers: { [CSRF_HEADER]: "1" },
    });
    expect(second.status()).toBe(201);
  }

  // evaluation-2.md CR7 — a fresh account renders every list/table view (/sources, /pipelines) as
  // an EMPTY STATE (structurally 1 element). Seeded the same way `e2e/hel908-full-flow.spec.ts`
  // does (a real API-created static source + a pipeline rooted on it), so those routes render a
  // real row.
  const sourceRes = await request.post("/api/data-sources", {
    data: {
      name: SOURCE_NAME,
      type: "static",
      columns: [
        { name: "amount", type: "integer" },
        { name: "category", type: "string" },
      ],
      rows: [
        [10, "a"],
        [20, "b"],
      ],
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(sourceRes.status()).toBe(201);
  const source = await sourceRes.json();
  const pipelineRes = await request.post("/api/pipelines", {
    data: { name: PIPELINE_NAME, roots: [{ sourceId: source.id }] },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(pipelineRes.status()).toBe(201);
  const pipeline = await pipelineRes.json();
  // skeptic-final-2.md / 2B CR2 — a pipeline with only a root renders NO step card; a real
  // `limit` step gives `/pipelines/:id` a step card to expand.
  const stepRes = await request.post(`/api/pipelines/${pipeline.id}/steps`, {
    data: { type: "limit", config: { count: 2 } },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(stepRes.status()).toBe(201);

  // HEL-1578: the Home page only renders Open / Retry, timeline marks and Up next links when a pipeline has an
  // unresolved failed run and a schedule. Seeded for the `/home` cell ONLY, so every other view's population is
  // unchanged (a run history on `/pipelines/:id` would change it).
  if (options.seedHomeActivity === true) {
    seedPipelineRuns(pipeline.id, await currentUserId(request), [
      { status: "succeeded", hoursAgo: 8 },
      { status: "failed", hoursAgo: 3, errorLog: "source returned 0 rows" },
    ]);
    const scheduleRes = await request.put(`/api/pipelines/${pipeline.id}/schedule`, {
      data: { kind: "interval", expression: "3h", timezone: "UTC", enabled: true },
      headers: { [CSRF_HEADER]: "1" },
    });
    expect(scheduleRes.status()).toBe(200);
  }

  // HEL-1805: `/connectors` renders an empty state on a fresh account, so its row controls were never measured.
  if (options.seedConnector === true) {
    const connectorRes = await request.post("/api/connectors", {
      data: {
        name: CONNECTOR_NAME,
        kind: "rest_api",
        baseUrl: "https://guard-connector.invalid",
        credential: "",
        config: { authType: "none" },
      },
      headers: { [CSRF_HEADER]: "1" },
    });
    expect(connectorRes.status(), await connectorRes.text()).toBe(201);
  }

  // HEL-1288: store the theme; every cell's first `goto` applies it (no separate reload), and
  // each cell asserts `data-theme` after that load.
  // Root cause of the earlier `/settings` 24-vs-25 (probe, HEL-1288 cycle 5): the audit-log table on
  // `/settings` lists the user's audit events and `INTERACTIVE_SELECTOR` includes `tbody tr`, so a
  // session that never LOGGED IN has one row ("Registered account") while a real login adds a second
  // ("Signed in", `auth.login`). The harness therefore performs a real login over the API (same
  // audit event as the UI form, no browser round-trips) and hands that session's cookie to the page,
  // which keeps the measured population identical to a UI login. The audit table's 5 sort buttons
  // also load async, so the `/settings` cell gates on them.
  const loginRes = await request.post("/api/auth/login", {
    data: { email: creds.email, password: creds.password },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(loginRes.status()).toBe(200);
  // HEL-1572: `HEL1572_TYPE_STYLE=mono` re-runs the whole guard with Mono saved server-side (the same session
  // cookie the page receives below), and the cell asserts Mono is really on before probing.
  await seedTypeStyle(request, typeStyleUnderTest());
  await page.context().addCookies((await request.storageState()).cookies);
  await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
  await gotoAndAwaitAppBoot(page, "/dashboards");
  await assertTypeStyleActive(page, typeStyleUnderTest());
  await expect(page.getByRole("button", { name: DASH_NAME, exact: true })).toBeVisible();
  return { client, pipelineId: pipeline.id as string };
}

/** HEL-1805: the seeded connector's row, actions trigger and (only where mounted, i.e. at/above the 1100px
 *  `TEST_CONNECTION_MENU_BREAKPOINT_PX`; below it "Test connection" is a menu item) "Test connection" button must have
 *  been PROBED. `probed` is the sampled set `probeView` fills in (`sampledDocIds`), NOT its returned `docIds`: a view
 *  over `MAX_ELEMENTS_PER_VIEW` is sampled evenly and a sampled-out control still counts as "in the view" for the
 *  partition check while never being measured. Fails the cell loudly; logs the result per cell. */
export async function assertConnectorControlsCovered(
  page: Page,
  probed: Set<string>,
  width: number,
  label: string,
) {
  const docId = async (loc: Locator) => {
    await expect(loc).toHaveCount(1);
    return loc.getAttribute(DOC_ID_ATTR);
  };
  const row = page.locator("tr.connectors-page__row", { hasText: CONNECTOR_NAME });
  const trigger = page.getByRole("button", { name: `${CONNECTOR_NAME} actions`, exact: true });
  const test = page.getByRole("button", { name: "Test connection", exact: true });
  const ids: Record<string, string | null> = {
    row: await docId(row),
    trigger: await docId(trigger),
  };
  if (width >= 1100) ids["test-connection"] = await docId(test);
  else await expect(test).toHaveCount(0);
  for (const [name, id] of Object.entries(ids)) {
    expect(id, `${name} was stamped`).not.toBeNull();
    expect(
      probed.has(id ?? ""),
      `HEL-1805: connector ${name} (doc id ${id}) was visible but NOT probed (sampled out) in "${label}"`,
    ).toBe(true);
  }
  console.log(
    `[HEL-1805 guard] connector controls probed in "${label}" at ${width}px: ${Object.entries(ids)
      .map(([n, id]) => `${n}=${id}`)
      .join(", ")}${width >= 1100 ? "" : " (Test connection is a menu item here, not mounted)"}`,
  );
}
