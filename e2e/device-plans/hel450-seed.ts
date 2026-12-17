import { expect, type APIRequestContext } from "@playwright/test";
import { CSRF_HEADER, registerUser, type Credentials } from "../support/auth";

// HEL-450 device-plan seed: one user, one "all kinds" dashboard (every PanelKind, complete lg/md/sm/xs layout) and two
// more dashboards for the switcher. Everything over HTTP through one cookie-holding context.

const CSRF = { [CSRF_HEADER]: "1" };
export const ALL_KINDS = "HEL450 all kinds";
export const SWITCH_NAMES = ["HEL450 second board", "HEL450 third board"] as const;
export const LONG_MARKDOWN = Array.from(
  { length: 40 },
  (_, i) =>
    `Paragraph ${i + 1}: the quick brown fox jumps over the lazy dog, again and again, to fill a line.`,
).join("\n\n");

export interface Item {
  panelId: string;
  x: number;
  y: number;
  w: number;
  h: number;
}
export type Layout = Record<"lg" | "md" | "sm" | "xs", Item[]>;

export interface Seeded {
  creds: Credentials;
  dashboardId: string;
  otherIds: string[];
  panelIds: Record<string, string>;
}

async function post<T>(api: APIRequestContext, url: string, data: unknown): Promise<T> {
  const res = await api.post(url, { data, headers: CSRF });
  expect(res.status(), `POST ${url} ${await res.text()}`).toBeLessThan(300);
  return (await res.json()) as T;
}

/** The dashboard's stored layout and version (the list route is the only authenticated read). */
export async function readLayout(
  api: APIRequestContext,
  dashboardId: string,
): Promise<{ layout: Layout; layoutVersion: number }> {
  const res = await api.get("/api/dashboards?limit=500");
  expect(res.status()).toBe(200);
  const items = (
    (await res.json()) as { items: { id: string; layout: Layout; layoutVersion: number }[] }
  ).items;
  const found = items.find((d) => d.id === dashboardId);
  if (!found) throw new Error(`dashboard ${dashboardId} not in the list`);
  return { layout: found.layout, layoutVersion: found.layoutVersion };
}

export async function seedAllKinds(api: APIRequestContext): Promise<Seeded> {
  const creds = await registerUser(api, { prefix: "hel450", displayName: "HEL-450" });
  const dash = await post<{ id: string }>(api, "/api/dashboards", { name: ALL_KINDS });
  const cols = Array.from({ length: 10 }, (_, i) => ({
    name: `wide_column_name_${i}`,
    type: i === 0 ? "string" : "integer",
  }));
  const rows = Array.from({ length: 12 }, (_, r) => [
    `row ${r}`,
    ...cols.slice(1).map((_, c) => 1000 * r + c),
  ]);
  const source = await post<{ id: string }>(api, "/api/data-sources", {
    name: "hel450-wide",
    type: "static",
    columns: cols,
    rows,
  });
  const pipe = await post<{ id: string }>(api, "/api/pipelines", {
    name: "hel450 pipeline",
    roots: [{ sourceId: source.id }],
    steps: [],
    outputs: [
      { kind: "table", name: "hel450 table", config: {} },
      {
        kind: "metric",
        name: "hel450 metric",
        config: { fieldMapping: { value: "wide_column_name_1" }, aggregation: { agg: "sum" } },
      },
      {
        kind: "chart",
        name: "hel450 chart",
        config: {
          chartType: "bar",
          fieldMapping: { xAxis: "wide_column_name_0", yAxis: "wide_column_name_1" },
        },
      },
    ],
  });
  await post(api, `/api/pipelines/${pipe.id}/run`, {});
  const listRes = await api.get(`/api/pipelines/${pipe.id}/outputs`);
  const outs = ((await listRes.json()) as { items: { id: string; kind: string }[] }).items;
  const outId = (kind: string) => outs.find((o) => o.kind === kind)!.id;
  const form = await post<{ id: string }>(api, "/api/data-sources", {
    name: "hel450-form",
    type: "static",
    columns: [
      { name: "note", type: "string" },
      { name: "quantity", type: "integer", required: true },
    ],
    rows: [],
  });
  const panelIds: Record<string, string> = {};
  const mk = async (title: string, type: string, config: unknown) => {
    const p = await post<{ id: string }>(api, "/api/panels", {
      dashboardId: dash.id,
      title,
      type,
      config,
    });
    panelIds[title] = p.id;
    return p.id;
  };
  const order: string[] = [];
  order.push(await mk("Output table", "output", { outputId: outId("table") }));
  order.push(await mk("Output metric", "output", { outputId: outId("metric") }));
  order.push(await mk("Output chart", "output", { outputId: outId("chart") }));
  order.push(await mk("Plain text", "text", { content: "A short text panel." }));
  order.push(await mk("Long markdown", "markdown", { content: LONG_MARKDOWN }));
  order.push(await mk("Image", "image", { imageUrl: "/pwa-192x192.png", imageFit: "cover" }));
  order.push(await mk("Divider", "divider", { orientation: "horizontal" }));
  order.push(
    await mk("Form", "form", {
      dataSourceId: form.id,
      fields: [
        { sourceField: "note", control: "text", label: "Note", required: true },
        { sourceField: "quantity", control: "number", label: "Quantity", required: true },
      ],
      submit: { writeMode: "append" },
    }),
  );
  const m1 = await mk("Group member one", "text", { content: "Member one." });
  const m2 = await mk("Group member two", "markdown", { content: "Member two body." });
  order.push(
    await mk("Group", "group", {
      members: [{ panelId: m1 }, { panelId: m2 }],
      arrangement: "auto",
    }),
  );
  const otherIds: string[] = [];
  for (const name of SWITCH_NAMES) {
    const d = await post<{ id: string }>(api, "/api/dashboards", { name });
    otherIds.push(d.id);
    await post(api, "/api/panels", {
      dashboardId: d.id,
      title: `${name} note`,
      type: "markdown",
      config: { content: `${name} body` },
    });
  }
  return {
    creds,
    dashboardId: dash.id,
    otherIds,
    panelIds: { ...panelIds, order: order.join(",") },
  };
}
