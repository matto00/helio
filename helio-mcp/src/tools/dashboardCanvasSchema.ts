/**
 * HEL-2084 — the zod input mirror of `schemas/dashboards/dashboard-appearance.schema.json#/$defs/canvas`, shared by
 * `update_dashboard`, `propose_dashboard`, `apply_proposal` and `apply_combined_proposal`. Zod only (no `HelioApi`, no
 * server): `write.test.ts`'s header explains why the big registration files stay out of unit tests.
 *
 * Never stricter than the server: hex stops accept either case (the server lowercases them on store); `uploadId` is the
 * lowercase canonical UUID only, exactly as the schema's pattern. Validation and the upload-ownership check stay the
 * server's; `shared-test-fixtures/dashboard-background/` and `dashboardCanvasSeam.test.ts` pin the two together.
 */

import { z } from "zod";

const HEX_STOP = /^#[0-9a-fA-F]{6}$/;
const UPLOAD_ID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

export const GRADIENT_DIRECTIONS = [
  "to-bottom",
  "to-right",
  "to-bottom-right",
  "to-top-right",
  "radial",
] as const;

export const canvasSchema = z.discriminatedUnion("kind", [
  z.strictObject({
    kind: z.literal("gradient"),
    stops: z.array(z.string().regex(HEX_STOP)).min(2).max(3),
    direction: z.enum(GRADIENT_DIRECTIONS),
  }),
  z.strictObject({ kind: z.literal("texture"), texture: z.enum(["grain", "paper"]) }),
  z.strictObject({
    kind: z.literal("image"),
    uploadId: z.string().regex(UPLOAD_ID),
    fit: z.enum(["cover", "contain"]),
  }),
]);

/** `update_dashboard`'s `appearance`: `canvas` an object sets it, `null` clears it, absent keeps the stored one. */
export const updateDashboardAppearanceSchema = z.strictObject({
  background: z.string(),
  gridBackground: z.string(),
  canvas: canvasSchema.nullable().optional(),
});

/** Shared description of a proposal's optional `appearance` (the new dashboard's background). */
export const APPEARANCE_DOC =
  "Optional background of the new dashboard: BOTH `background` and `gridBackground` (CSS colours) are required when " +
  'given, and `canvas` is optional: a gradient `{kind:"gradient", stops:[2-3 "#rrggbb"], direction}`, a texture ' +
  '`{kind:"texture", texture:"grain"|"paper"}` or an image `{kind:"image", uploadId, fit}` of an upload you own. ' +
  "A foreign or missing upload, a malformed canvas or a missing colour is refused with a 400 and nothing is created.";

/** A proposal's `appearance`: the PATCH contract (both colours required) with an optional `canvas`. */
export const proposalAppearanceSchema = z.strictObject({
  background: z.string(),
  gridBackground: z.string(),
  canvas: canvasSchema.optional(),
});
