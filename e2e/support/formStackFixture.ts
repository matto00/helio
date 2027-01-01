import {
  expect,
  type APIRequestContext,
  type Browser,
  type BrowserContext,
} from "@playwright/test";

import {
  attachContextApiCounter,
  MAX_WINDOW_TARGET,
  MAX_WINDOW_WITH_BACKGROUND,
  type ContextApiCounter,
} from "./apiRequestCounter";
import { currentUserId, registerUser } from "./auth";

// HEL-2109: the form live-region specs (HEL-1819) each drive a seven-panel dashboard stack. The backend limits every
// session user to 120 /api requests per 60 s window, and one shared owner used to take seeding, seven stack loads, the
// submit and the cleanup, so the submit was sometimes refused 429 and the status region stayed empty. Every
// principal here is fresh per test and is guarded by a context counter attached before its first call.

const CSRF = { "X-Helio-Requested-With": "1" };
const DEV_PORT = process.env.DEV_PORT ?? "5173";
const BASE_URL = `http://localhost:${DEV_PORT}`;
const RUN = Date.now();

export const FORM_TITLE = `HEL1819 multi-field form ${RUN}`;

export interface Actor {
  label: string;
  context: BrowserContext;
  counted: ContextApiCounter;
}

export async function newActor(browser: Browser, label: string): Promise<Actor> {
  const context = await browser.newContext({ baseURL: BASE_URL });
  // Attached before the first call on the context so registration and seeding are counted too.
  const counted = attachContextApiCounter(context);
  await registerUser(context.request, { prefix: "hel1819", label, displayName: "HEL1819" });
  return { label, context, counted };
}

async function postJson<T>(request: APIRequestContext, url: string, data: unknown): Promise<T> {
  const res = await request.post(url, { data, headers: CSRF });
  expect(res.status(), `${url}: ${await res.text()}`).toBeLessThan(300);
  return (await res.json()) as T;
}

async function deleteOk(request: APIRequestContext, url: string): Promise<void> {
  const res = await request.delete(url, { headers: CSRF });
  expect(res.status(), `cleanup DELETE ${url}: ${await res.text()}`).toBeLessThan(300);
}

/** Everything one seeding created, so the cleanup can delete all of it. */
interface Seeded {
  dashboardId: string;
  pipelineId: string;
  sourceIds: string[];
}

async function seedStack(api: APIRequestContext): Promise<Seeded> {
  const counterSource = await postJson<{ id: string }>(api, "/api/data-sources", {
    name: `HEL1819 counts ${RUN}`,
    type: "static",
    columns: [
      { name: "occurred_at", type: "timestamp" },
      { name: "delta", type: "integer", required: true },
      { name: "value", type: "integer" },
    ],
    rows: [],
  });
  const noteSource = await postJson<{ id: string }>(api, "/api/data-sources", {
    name: `HEL1819 notes ${RUN}`,
    type: "static",
    columns: [
      { name: "note", type: "string", required: true },
      { name: "qty", type: "integer" },
    ],
    rows: [],
  });
  const chartSource = await postJson<{ id: string }>(api, "/api/data-sources", {
    name: `HEL1819 chart ${RUN}`,
    type: "static",
    columns: [
      { name: "region", type: "string", required: true },
      { name: "revenue", type: "integer", required: true },
    ],
    rows: [
      ["East", 100],
      ["West", 150],
    ],
  });
  const pipeline = await postJson<{ id: string }>(api, "/api/pipelines", {
    name: `HEL1819 pipeline ${RUN}`,
    roots: [{ sourceId: chartSource.id }],
  });
  const output = await postJson<{ id: string }>(api, `/api/pipelines/${pipeline.id}/outputs`, {
    kind: "chart",
    name: `HEL1819 output ${RUN}`,
    config: { chartType: "bar", fieldMapping: { xAxis: "region", yAxis: "revenue" } },
  });
  await postJson(api, `/api/pipelines/${pipeline.id}/run`, {});
  const dashboardId = (
    await postJson<{ id: string }>(api, "/api/dashboards", { name: `HEL1819 ${RUN}` })
  ).id;
  const panel = (title: string, type: string, config: unknown) =>
    postJson(api, "/api/panels", { dashboardId, title, type, config });
  await panel("Output panel", "output", { outputId: output.id });
  await panel("Text panel", "text", { content: "Ticker text" });
  await panel("Markdown panel", "markdown", { content: "# Heading\nBody text body text" });
  await panel("Image panel", "image", { imageUrl: "/favicon.svg", imageFit: "cover" });
  await panel("Divider panel", "divider", { orientation: "horizontal" });
  await panel(FORM_TITLE, "form", {
    dataSourceId: noteSource.id,
    fields: [
      { sourceField: "note", control: "text", label: "Note" },
      { sourceField: "qty", control: "number", label: "Quantity" },
    ],
    submit: { writeMode: "append" },
  });
  await panel("Compact counter", "form", {
    dataSourceId: counterSource.id,
    fields: [{ sourceField: "delta", control: "counter", label: "Widgets", step: 5 }],
    submit: { writeMode: "append", resetOnSuccess: false },
  });
  return {
    dashboardId,
    pipelineId: pipeline.id,
    sourceIds: [counterSource.id, noteSource.id, chartSource.id],
  };
}

/** Dependency order: the dashboard (its panels), then the pipeline (and its Outputs), then the sources. */
async function cleanupStack(api: APIRequestContext, seeded: Seeded): Promise<void> {
  await deleteOk(api, `/api/dashboards/${seeded.dashboardId}`);
  await deleteOk(api, `/api/pipelines/${seeded.pipelineId}`);
  for (const id of seeded.sourceIds) await deleteOk(api, `/api/data-sources/${id}`);
}

/**
 * One test's principals: `owner` seeded the dashboard (and drives the page unless a separate `viewer` was asked
 * for), and the optional `viewer` is an editor grantee that drives the page instead.
 */
export class FormStack {
  readonly owner: Actor;
  readonly viewer: Actor;
  private constructor(
    owner: Actor,
    viewer: Actor,
    private readonly seeded: Seeded,
  ) {
    this.owner = owner;
    this.viewer = viewer;
  }

  get dashboardId(): string {
    return this.seeded.dashboardId;
  }

  /** The principals, deduplicated. */
  private actors(): Actor[] {
    return this.owner === this.viewer ? [this.owner] : [this.owner, this.viewer];
  }

  static async create(
    browser: Browser,
    label: string,
    options: { separateViewer?: boolean } = {},
  ): Promise<FormStack> {
    const owner = await newActor(browser, `${label}-owner`);
    const seeded = await seedStack(owner.context.request);
    let viewer = owner;
    if (options.separateViewer) {
      viewer = await newActor(browser, `${label}-viewer`);
      await postJson(owner.context.request, `/api/dashboards/${seeded.dashboardId}/permissions`, {
        granteeId: await currentUserId(viewer.context.request),
        role: "editor",
      });
    }
    return new FormStack(owner, viewer, seeded);
  }

  /** Deletes everything it seeded (each call asserted 2xx), closes the contexts, then asserts every principal's budget. */
  async dispose(): Promise<void> {
    try {
      await cleanupStack(this.owner.context.request, this.seeded);
    } finally {
      for (const actor of this.actors()) {
        await actor.counted.counter.settle();
        console.log(`[HEL-2109 guard] ${actor.label}: ${actor.counted.counter.describe()}`);
      }
      await Promise.all(this.actors().map((a) => a.context.close()));
    }
    const over = this.actors().filter((a) => {
      const r = a.counted.counter.report();
      const overBudget =
        r.maxWindow > MAX_WINDOW_TARGET || r.maxWindowWithBackground > MAX_WINDOW_WITH_BACKGROUND;
      return overBudget || r.count429 > 0;
    });
    expect(
      over.map((a) => `${a.label}: ${a.counted.counter.describe()}`),
      `every principal stays inside the rate budget (max 60s window <= ${MAX_WINDOW_TARGET}, zero 429s)`,
    ).toEqual([]);
  }
}
