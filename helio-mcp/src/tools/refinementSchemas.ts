/**
 * Zod schemas for `apply_patch_set`'s hand-authorable `PatchSet` shape, split out of
 * `refinement.ts` for the same TS2589 ("Type instantiation is excessively deep") reason
 * `pipelineProposalValidation.ts` documents: a unit test that decodes a real payload through
 * these schemas (design.md D7 — no green typecheck is admissible consumer evidence) could not
 * also pull `refinement.ts`'s `server.registerTool(...)`/`McpServer` surface into the compile
 * graph under Jest when this was split out; it now can.
 *
 * Mirrors `PatchSetProtocol.scala`'s recognized `target.kind`/`op` sets — `patch` stays an
 * untyped passthrough (`z.record(z.string(), z.unknown())`, absent for `op: "delete"`), same
 * convention `proposal.ts`'s own `panelSchema.config` already uses for a per-kind opaque
 * payload.
 *
 * HEL-914 (found during the 6b conformance sweep): `dataType` retired outright (HEL-904),
 * `output` added (HEL-907 task 1.2), and `parentId` added (task 5.1) -- all THREE were missing
 * from the pre-existing inline schema. Because zod strips unrecognized keys by default, a
 * hand-authored `target.parentId` sent through `apply_patch_set`'s `patchSet` argument was
 * SILENTLY DROPPED before ever reaching the backend -- exactly the "wire-shape break with every
 * gate green" class design.md D7 exists to catch.
 */

import { z } from "zod";
import { PATCH_SET_TARGET_KINDS } from "./patchSetTargetKinds.js";

export const editTargetSchema = z.object({
  kind: z.enum(PATCH_SET_TARGET_KINDS),
  id: z.string().optional(),
  /** HEL-914 task 5.1: names the parent resource a not-yet-existing CHILD resource is created
   *  under -- REQUIRED for a create targeting a child kind (`pipelineStep` and, HEL-1639, `output`: both
   *  name the pipeline) and must be OMITTED for update/delete and for a `panel` create. */
  parentId: z.string().optional(),
  /** HEL-1639: create edits only -- a short name a LATER `panel` create of the same set binds to with
   *  `patch.config.outputId = "$ref:<ref>"`. Zod strips unknown keys, so without this field a hand-authored ref would be
   *  silently dropped before reaching the backend and the panel create would fail with a dangling reference. */
  ref: z.string().optional(),
  /** HEL-1458: the server-issued hash of the target's state when the patch set was proposed/previewed. Zod strips
   *  unknown keys, so without this field the fingerprint `propose_patch_set` stamps would be silently dropped here and
   *  `apply_patch_set` left unprotected. */
  fingerprint: z.string().min(1).optional(),
});

export const editSchema = z.object({
  target: editTargetSchema,
  op: z.enum(["update", "delete", "create"]),
  patch: z.record(z.string(), z.unknown()).optional(),
});

export const patchSetSchema = z.object({
  summary: z.string().optional(),
  edits: z.array(editSchema),
});
