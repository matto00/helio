import { expect, type APIRequestContext } from "@playwright/test";

export const CSRF_HEADER = "X-Helio-Requested-With";

export const AUTH = { prefix: "hel1090", displayName: "HEL-1090", isolate: true } as const;

export interface Created {
  id: string;
}

// Every control HEL-1083..1089 shipped, in authored order — the assembled-panel tab-order proof
// needs all eight represented, including `file` (HEL-1086) and `counter` (HEL-1088/1089).
// `date` requires a `timestamp`-typed column and `file` requires `binary-ref`
// (`FormSchemaConsistency.FittingControls` — a `string`-typed column does not fit either).
// `occurred_at` (timestamp) / `value` (numeric, non-required) are required by name, unconditionally,
// the moment ANY field in the config uses `control: "counter"` (`checkCounterRowShape`) — regardless
// of which declared field that counter is bound to (here, `tally`).
export async function seedDataset(request: APIRequestContext, name: string): Promise<Created> {
  const res = await request.post("/api/data-sources", {
    data: {
      name,
      type: "static",
      columns: [
        { name: "note", type: "string" },
        { name: "details", type: "string" },
        { name: "quantity", type: "integer", required: true },
        { name: "occurredOn", type: "timestamp" },
        { name: "status", type: "string" },
        { name: "urgent", type: "boolean" },
        { name: "attachment", type: "binary-ref" },
        { name: "tally", type: "integer" },
        { name: "occurred_at", type: "timestamp" },
        { name: "value", type: "integer" },
      ],
      rows: [],
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(res.status()).toBe(201);
  return res.json();
}

export async function seedDashboard(request: APIRequestContext): Promise<Created> {
  const res = await request.post("/api/dashboards", {
    data: { name: "HEL-1090 e2e Dashboard" },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(res.status()).toBe(201);
  return res.json();
}

export async function seedAssembledFormPanel(
  request: APIRequestContext,
  dashboardId: string,
  dataSourceId: string,
): Promise<Created> {
  const res = await request.post("/api/panels", {
    data: {
      dashboardId,
      title: "HEL-1090 Assembled Form",
      type: "form",
      config: {
        dataSourceId,
        fields: [
          { sourceField: "note", control: "text", label: "Note", required: true },
          { sourceField: "details", control: "textarea", label: "Details" },
          { sourceField: "quantity", control: "number", label: "Quantity", required: true },
          { sourceField: "occurredOn", control: "date", label: "Occurred on" },
          {
            sourceField: "status",
            control: "select",
            label: "Status",
            options: ["open", "closed"],
          },
          { sourceField: "urgent", control: "checkbox", label: "Urgent" },
          { sourceField: "attachment", control: "file", label: "Attachment" },
          { sourceField: "tally", control: "counter", label: "Tally", step: 1 },
        ],
        submit: { writeMode: "append" },
      },
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(res.status()).toBe(201);
  return res.json();
}

export async function placeAtDefaultSize(
  request: APIRequestContext,
  dashboardId: string,
  panelId: string,
): Promise<void> {
  // w:2,h:2 mirrors the "normal" (non-deliberately-undersized) placement `hel1087-form-submit-
  // path.spec.ts` uses for its UI-driven assertions — the deliberately tiny w:1,h:1 in
  // `hel1085-form-field-renderers-keyboard.spec.ts` exercises a different (overflow/D8) claim.
  // Form panels get no server-computed default size (`placeDefaultLayout` only fires for
  // `OutputPanel`s — `PanelService.scala`), so "default size" for a form panel is this repo's own
  // established sibling-spec convention, recorded here rather than invented silently.
  const res = await request.post(`/api/dashboards/${dashboardId}/auto-layout`, {
    data: { items: [{ panelId, w: 2, h: 2 }] },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(res.status()).toBe(200);
}

export async function deleteSource(request: APIRequestContext, id: string): Promise<void> {
  await request.delete(`/api/data-sources/${id}`, { headers: { [CSRF_HEADER]: "1" } });
}

export async function deleteDashboard(request: APIRequestContext, id: string): Promise<void> {
  await request.delete(`/api/dashboards/${id}`, { headers: { [CSRF_HEADER]: "1" } });
}
