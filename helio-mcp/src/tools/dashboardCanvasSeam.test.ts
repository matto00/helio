/**
 * HEL-2084 D6 seam. helio-mcp's canvas input schema accepts every canvas in
 * `shared-test-fixtures/dashboard-background/*.json` (written by the server's `DashboardBackgroundSeamSpec`) and
 * `update_dashboard` sends it byte-equal; it rejects what `schemas/dashboards/dashboard-appearance.schema.json#/$defs/canvas`
 * rejects for the kind, key, stop-count and upload-id rules, and is never stricter than the server on hex case.
 */

import * as fs from "node:fs";
import * as path from "node:path";

import type { HelioApi } from "../helioApi.js";
import { canvasSchema, updateDashboardAppearanceSchema } from "./dashboardCanvasSchema.js";
import { updateDashboardHandler } from "./scheduleTools.js";

const dir = path.resolve(__dirname, "../../../shared-test-fixtures/dashboard-background");

interface Fixture {
  name: string;
  color: string;
  gridColor: string;
  canvas?: unknown;
}

const fixtures: Fixture[] = fs
  .readdirSync(dir)
  .filter((f) => f.endsWith(".json"))
  .sort()
  .map((f) => ({ name: f, ...JSON.parse(fs.readFileSync(path.join(dir, f), "utf8")) }));

const withCanvas = fixtures.filter((f) => f.canvas !== undefined);

describe("dashboard background canvas seam (helio-mcp vs the server)", () => {
  it("covers every kind the server writes", () => {
    expect(withCanvas.map((f) => (f.canvas as { kind: string }).kind).sort()).toEqual([
      "gradient",
      "image",
      "texture",
    ]);
  });

  it.each(withCanvas.map((f) => [f.name, f] as const))(
    "parses %s and sends its canvas unchanged in the PATCH body",
    async (_name, fixture) => {
      const appearance = updateDashboardAppearanceSchema.parse({
        background: fixture.color,
        gridBackground: fixture.gridColor,
        canvas: fixture.canvas,
      });
      const bodies: unknown[] = [];
      const api = {
        updateDashboard: async (_id: string, input: unknown) => {
          bodies.push(input);
          return {};
        },
      } as unknown as HelioApi;
      await updateDashboardHandler(api, { dashboardId: "d", appearance });
      const sent = (bodies[0] as { appearance: { canvas: unknown } }).appearance.canvas;
      // Key order is not part of the JSON contract (zod emits schema order); every key and value must survive.
      expect(sent).toEqual(fixture.canvas);
    },
  );

  const good = { kind: "gradient", stops: ["#9ca3af", "#a1a1aa"], direction: "radial" };
  const uuid = "3f2b8c1e-5a47-4d1e-9c0a-7b6e2d1f4a90";

  it.each([
    ["unknown kind", { kind: "video" }],
    ["one stop", { ...good, stops: ["#9ca3af"] }],
    ["four stops", { ...good, stops: ["#000000", "#111111", "#222222", "#333333"] }],
    ["an extra key on a gradient", { ...good, extra: 1 }],
    ["an extra key on a texture", { kind: "texture", texture: "paper", extra: 1 }],
    ["an unknown direction", { ...good, direction: "diagonal" }],
    ["an unknown texture", { kind: "texture", texture: "marble" }],
    ["a short hex stop", { ...good, stops: ["#fff", "#000"] }],
    ["an uppercase uploadId", { kind: "image", uploadId: uuid.toUpperCase(), fit: "cover" }],
    [
      "a non-UUID uploadId",
      { kind: "image", uploadId: "https://example.test/a.png", fit: "cover" },
    ],
    ["an unknown fit", { kind: "image", uploadId: uuid, fit: "stretch" }],
    ["a missing fit", { kind: "image", uploadId: uuid }],
  ])("rejects %s", (_name, canvas) => {
    expect(canvasSchema.safeParse(canvas).success).toBe(false);
  });

  it("accepts uppercase hex stops, as the server does (it lowercases them on store)", () => {
    expect(canvasSchema.safeParse({ ...good, stops: ["#9CA3AF", "#A1A1AA"] }).success).toBe(true);
  });

  it("accepts canvas: null (clear) and an absent canvas (keep) on the appearance", () => {
    const colours = { background: "#111111", gridBackground: "#222222" };
    expect(updateDashboardAppearanceSchema.safeParse({ ...colours, canvas: null }).success).toBe(
      true,
    );
    expect(updateDashboardAppearanceSchema.safeParse(colours).success).toBe(true);
    expect(updateDashboardAppearanceSchema.safeParse({ ...colours, extra: 1 }).success).toBe(false);
  });
});
