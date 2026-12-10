import { expect, type APIRequestContext, type Page } from "@playwright/test";
import { CSRF_HEADER, currentUserId, registerAndLogin } from "./auth";
import { seedPipelineRuns } from "./homeSeed";

// HEL-1665 -- the shared fixture and per-frame recorder for the Home load-stability spec: seeds the HEL-1642 user
// (four dashboards, one pipeline whose runs all succeeded, so the opening sentence is the default "All quiet"), holds
// `GET /api/dashboards` and `GET /api/home-summary` so they can be released one at a time, and samples the geometry
// that must not move on EVERY animation frame (not just before/after: a transient mover is the defect).

export interface Sample {
  runsTop: number | null;
  contentTop: number | null;
  shelfTop: number | null;
  shelfHeadH: number | null;
  openingH: number | null;
  sentenceH: number | null;
  shelfCardH: number | null;
  runsHeadH: number | null;
  legend: boolean;
  link: boolean;
  fonts: string;
}

export interface ShiftEntry {
  value: number;
  sources: string[];
}

export async function post<T>(request: APIRequestContext, url: string, data: unknown): Promise<T> {
  const res = await request.post(url, { data, headers: { [CSRF_HEADER]: "1" } });
  expect(res.status(), `${url}: ${await res.text()}`).toBe(201);
  return (await res.json()) as T;
}

/** Registers an isolated user with the HEL-1642 Home fixture; returns the user id (for exact-id cleanup records). */
export async function seedHome(
  page: Page,
  request: APIRequestContext,
  label: string,
  options: { metric?: boolean } = {},
): Promise<string> {
  await registerAndLogin(page, request, {
    prefix: "hel1665h",
    displayName: "HEL-1665 Home",
    domain: "example.com",
    label,
    isolate: true,
  });
  const userId = await currentUserId(request);
  const source = await post<{ id: string }>(request, "/api/data-sources", {
    name: "HEL-1665 Home Source",
    type: "static",
    columns: [
      { name: "note", type: "string", required: true },
      ...(options.metric === true ? [{ name: "amount", type: "integer" }] : []),
    ],
    rows: [options.metric === true ? ["seed", 100] : ["seed"]],
  });
  const pipeline = await post<{ id: string }>(request, "/api/pipelines", {
    name: "hel1665-orders-sync",
    roots: [{ sourceId: source.id }],
  });
  const output = await post<{ id: string }>(request, `/api/pipelines/${pipeline.id}/outputs`, {
    kind: "table",
    name: "T",
    config: {},
  });
  let firstDashboardId = "";
  for (const [index, name] of ["Ops", "Sales", "Growth", "Support"].entries()) {
    const dashboard = await post<{ id: string }>(request, "/api/dashboards", {
      name: `HEL-1665 ${name}`,
    });
    if (index === 0) firstDashboardId = dashboard.id;
    if (index < 2) {
      for (const title of ["A", "B", "C"]) {
        await post(request, "/api/panels", {
          dashboardId: dashboard.id,
          title: `HEL-1665 ${name} ${title}`,
          type: "output",
          config: { outputId: output.id },
        });
      }
    }
  }
  if (options.metric === true)
    await seedMetricKeyNumber(request, source.id, pipeline.id, firstDashboardId);
  seedPipelineRuns(pipeline.id, userId, [
    { status: "succeeded", hoursAgo: 8 },
    { status: "succeeded", hoursAgo: 5 },
  ]);
  return userId;
}

/** HEL-2030: a metric Output with a two-point history (two real runs of the Home pipeline) bound to a panel of the
 *  first shelf dashboard, so Home shows a key number once the shelf content has loaded. */
async function seedMetricKeyNumber(
  request: APIRequestContext,
  sourceId: string,
  pipelineId: string,
  dashboardId: string,
): Promise<void> {
  const metric = await post<{ id: string }>(request, `/api/pipelines/${pipelineId}/outputs`, {
    kind: "metric",
    name: "HEL-2030 Rows",
    config: { fieldMapping: {}, aggregation: { value: "amount", agg: "sum" }, format: "integer" },
  });
  const put = async (amount: number) => {
    const res = await request.put(`/api/data-sources/${sourceId}/rows`, {
      data: { rows: [["seed", amount]] },
      headers: { [CSRF_HEADER]: "1" },
    });
    expect(res.status(), await res.text()).toBe(200);
  };
  const run = async () => {
    const res = await request.post(`/api/pipelines/${pipelineId}/run`, {
      data: {},
      headers: { [CSRF_HEADER]: "1" },
    });
    expect(res.status(), await res.text()).toBe(200);
  };
  await post(request, "/api/panels", {
    dashboardId,
    title: "HEL-2030 Revenue",
    type: "output",
    config: { outputId: metric.id },
  });
  await put(100);
  await run();
  await put(125);
  await run();
}

/** Installs the rAF recorder + layout-shift observer; call BEFORE `page.goto`. */
export async function installRecorder(page: Page): Promise<void> {
  await page.addInitScript(() => {
    const samples: unknown[] = [];
    const shifts: unknown[] = [];
    (window as unknown as { __h1665: unknown }).__h1665 = { samples, shifts };
    const top = (el: Element | null) => (el ? el.getBoundingClientRect().top : null);
    const height = (el: Element | null) => (el ? el.getBoundingClientRect().height : null);
    const frame = () => {
      const runs = document.querySelector(".home-runs");
      const head = runs?.querySelector(".home-section__head") ?? null;
      const shelf = document.querySelector(".home-section");
      samples.push({
        runsTop: top(runs),
        contentTop: top(head?.nextElementSibling ?? null),
        shelfTop: top(shelf),
        shelfHeadH: height(shelf?.querySelector(".home-section__head") ?? null),
        openingH: height(document.querySelector(".home-opening")),
        sentenceH: height(document.querySelector(".home-opening__sentence")),
        shelfCardH: height(document.querySelector(".home-shelf .home-card")),
        runsHeadH: height(head),
        legend: runs?.querySelector(".tl-legend") != null,
        link: shelf?.querySelector(".home-section__link") != null,
        fonts: document.fonts.status,
      });
      requestAnimationFrame(frame);
    };
    requestAnimationFrame(frame);
    const describe = (node: Node | null) => {
      if (!(node instanceof Element)) return "?";
      return `${node.tagName.toLowerCase()}.${String(node.className).replace(/\s+/g, ".")}`;
    };
    try {
      new PerformanceObserver((list) => {
        for (const entry of list.getEntries()) {
          const shift = entry as unknown as { value: number; sources?: { node: Node | null }[] };
          shifts.push({
            value: shift.value,
            sources: (shift.sources ?? []).map((s) => describe(s.node)),
          });
        }
      }).observe({ type: "layout-shift", buffered: true });
    } catch {
      // layout-shift is Chromium-only; the per-frame series is the assertion either way.
    }
  });
}

export interface Gates {
  releaseDashboards: () => void;
  releaseSummary: () => void;
}

/** Holds the two Home requests until released. `mutateSummary` rewrites the (real) summary body. */
export async function holdRequests(
  page: Page,
  mutateSummary?: (body: Record<string, unknown>) => void,
): Promise<Gates> {
  let releaseDashboards!: () => void;
  let releaseSummary!: () => void;
  const dashboards = new Promise<void>((resolve) => (releaseDashboards = resolve));
  const summary = new Promise<void>((resolve) => (releaseSummary = resolve));
  await page.route(/\/api\/dashboards(\?.*)?$/, async (route) => {
    if (route.request().method() !== "GET") return route.continue();
    await dashboards;
    return route.continue();
  });
  await page.route(/\/api\/home-summary(\?.*)?$/, async (route) => {
    await summary;
    if (mutateSummary === undefined) return route.continue();
    const response = await route.fetch();
    const body = (await response.json()) as Record<string, unknown>;
    mutateSummary(body);
    return route.fulfill({ response, json: body });
  });
  return { releaseDashboards, releaseSummary };
}

const APP_BOOT_TIMEOUT_MS = 30_000;

/** HEL-1850: navigates to `/home` (commit) and waits for the app to BOOT and answer `GET /api/dashboards`, so a
 *  following default-5 s assertion measures the shelf render and not the unbundled dev server's module graph, which
 *  alone takes ~5 s under CPU contention. Bounded, and the failure names what was late. Call after the gates are
 *  released and BEFORE any assertion on Home content. */
export async function gotoHomeAndAwaitDashboards(page: Page, onCommit?: () => void): Promise<void> {
  const answered = page.waitForResponse(
    (res) => res.request().method() === "GET" && /\/api\/dashboards(\?.*)?$/.test(res.url()),
    { timeout: APP_BOOT_TIMEOUT_MS },
  );
  await page.goto("/home", { waitUntil: "commit" });
  onCommit?.();
  await answered.catch(() => {
    throw new Error(
      `Home never requested/received GET /api/dashboards within ${APP_BOOT_TIMEOUT_MS} ms of navigation commit (app boot or the request is late)`,
    );
  });
}

export async function recorded(page: Page): Promise<{ samples: Sample[]; shifts: ShiftEntry[] }> {
  return page.evaluate(
    () => (window as unknown as { __h1665: { samples: Sample[]; shifts: ShiftEntry[] } }).__h1665,
  );
}

/** Frames recorded so far in which the runs card already exists. */
export async function framesWithRunsCard(page: Page): Promise<number> {
  return page.evaluate(
    () =>
      (
        window as unknown as { __h1665: { samples: { runsTop: number | null }[] } }
      ).__h1665.samples.filter((s) => s.runsTop !== null).length,
  );
}

export function spread(values: (number | null)[]): number {
  const present = values.filter((v): v is number => v !== null);
  return present.length === 0 ? 0 : Math.max(...present) - Math.min(...present);
}

export interface FontGate {
  /** Releases every held web-font request (and lets later ones through). */
  release: () => Promise<void>;
  /** How many web-font requests were held so far (non-vacuity: a green swap case must have held at least one). */
  held: () => number;
}

/** HEL-1737: holds the Google Fonts CSS and font-file requests so the page renders in its fallback faces until
 *  `release()`; the data requests are independent. Call BEFORE `page.goto`. */
export async function holdFonts(page: Page): Promise<FontGate> {
  const pending: { continue: () => Promise<void> }[] = [];
  let open = false;
  let count = 0;
  await page.route(/^https:\/\/fonts\.(googleapis|gstatic)\.com\//, async (route) => {
    count += 1;
    if (open) return route.continue();
    pending.push({ continue: () => route.continue() });
  });
  return {
    held: () => count,
    release: async () => {
      open = true;
      for (const held of pending.splice(0)) await held.continue().catch(() => undefined);
    },
  };
}

export interface RenderedFace {
  familyName: string;
  isCustomFont: boolean;
}

/** The faces Chromium actually rasterised an element's text with (CDP `CSS.getPlatformFontsForNode`), so "the
 *  fallback rendered" and "the web font rendered" are proven rather than assumed. */
export async function renderedFaces(page: Page, selector: string): Promise<RenderedFace[]> {
  const cdp = await page.context().newCDPSession(page);
  try {
    await cdp.send("DOM.enable");
    await cdp.send("CSS.enable");
    const { root } = await cdp.send("DOM.getDocument", { depth: 0 });
    const { nodeId } = await cdp.send("DOM.querySelector", { nodeId: root.nodeId, selector });
    const { fonts } = await cdp.send("CSS.getPlatformFontsForNode", { nodeId });
    // Newer Chromium appends the font backend ("Schibsted Grotesk (Fontations)"); keep only the family.
    return fonts.map((f) => ({
      familyName: f.familyName.replace(/ \([^)]*\)$/, ""),
      isCustomFont: f.isCustomFont,
    }));
  } finally {
    await cdp.detach();
  }
}
