// stepNarrowing.test.ts — HEL-384: union's picker inclusion, default config
// seed, and unionConfigOf narrowing helper. No pre-existing stepNarrowing
// test file covered join's narrowing to extend (per task 6.6's fallback: none
// exists for any op today), so this file focuses on the union additions.
// HEL-386 extends this file with the equivalent lookup coverage (task 6.6).

import { OP_TYPES, resolveDraftFallbackSchema } from "./stepNarrowing";
import type { Step } from "../types/step";

describe("resolveDraftFallbackSchema (HEL-1109 evaluation-1.md CR2 / skeptic-final-1.md)", () => {
  // Extracted as a pure function specifically so a test can control `steps`
  // ARRAY ORDER and `meta.parentStepId` INDEPENDENTLY -- the two things a
  // live UI-driven test cannot actually force to disagree, since
  // `handleAddLaneStep`'s own insertion (`anchorIndex + 1`) always keeps a
  // fresh draft array-adjacent to its true anchor.
  const draftStep = {
    id: "draft-1",
    opType: OP_TYPES[0],
    label: "x",
    config: {},
    enabled: true,
  } as Step;

  function schemaOf(name: string): { outputSchema: { name: string; type: string }[] } {
    return { outputSchema: [{ name, type: "string" }] };
  }

  // Scenario 2, made discriminating: the step array-adjacent to the draft
  // (by raw index) is a DIFFERENT step than the draft's real anchor
  // (`meta.parentStepId`) -- a state a live "+lane" click can never actually
  // produce (see the function's own doc comment), but which distinguishes
  // "resolve via the anchor" from "resolve via array position" cleanly.
  it("a lane draft (meta.parentStepId set) resolves from its TRUE anchor, not the array-adjacent step", () => {
    const anchorStep = {
      id: "anchor-1",
      opType: OP_TYPES[0],
      label: "x",
      config: {},
      enabled: true,
    } as Step;
    const unrelatedStep = {
      id: "unrelated-1",
      opType: OP_TYPES[0],
      label: "x",
      config: {},
      enabled: true,
    } as Step;
    // Contrived array order: the step immediately BEFORE the draft (by raw
    // index) is `unrelatedStep`, not `anchorStep` -- exactly the disagreement
    // a live "+lane" insertion can never produce.
    const steps = [anchorStep, unrelatedStep, draftStep];
    const entries: Record<string, { outputSchema: { name: string; type: string }[] }> = {
      [anchorStep.id]: schemaOf("anchor_field"),
      [unrelatedStep.id]: schemaOf("unrelated_field"),
    };
    const result = resolveDraftFallbackSchema(
      draftStep.id,
      steps,
      (id) => entries[id],
      () => [],
      { parentStepId: anchorStep.id },
    );
    expect(result).toEqual([{ name: "anchor_field", type: "string" }]);
  });

  it("a trunk draft (no parentStepId) walks backward to the nearest preceding step with an analyze entry", () => {
    const stepA = { id: "a-1", opType: OP_TYPES[0], label: "x", config: {}, enabled: true } as Step;
    const stepB = { id: "b-1", opType: OP_TYPES[0], label: "x", config: {}, enabled: true } as Step;
    const steps = [stepA, stepB, draftStep];
    const entries: Record<string, { outputSchema: { name: string; type: string }[] }> = {
      [stepA.id]: schemaOf("a_field"),
      [stepB.id]: schemaOf("b_field"),
    };
    const result = resolveDraftFallbackSchema(
      draftStep.id,
      steps,
      (id) => entries[id],
      () => [],
      undefined,
    );
    expect(result).toEqual([{ name: "b_field", type: "string" }]);
  });

  // Scenario 4 — multi-root: the ultimate fallback (no anchor entry found)
  // must match the draft's OWN root, not unconditionally whichever root
  // `getRootSourceSchema` would return first.
  it("falls back to the OWNING root's source schema on a multi-root pipeline, not always the first root", () => {
    const rootSchemas: Record<string, { name: string; type: string }[]> = {
      "root-1": [{ name: "root1_field", type: "string" }],
      "root-2": [{ name: "root2_field", type: "string" }],
    };
    const getRootSourceSchema = (rootId: string | undefined) =>
      rootId ? (rootSchemas[rootId] ?? []) : rootSchemas["root-1"];

    const result = resolveDraftFallbackSchema(
      draftStep.id,
      [draftStep],
      () => undefined,
      getRootSourceSchema,
      { rootId: "root-2" },
    );
    expect(result).toEqual([{ name: "root2_field", type: "string" }]);
  });

  it("a lane draft whose anchor has no analyze entry falls back to the anchor's OWN root, not the first root", () => {
    const rootSchemas: Record<string, { name: string; type: string }[]> = {
      "root-1": [{ name: "root1_field", type: "string" }],
      "root-2": [{ name: "root2_field", type: "string" }],
    };
    const getRootSourceSchema = (rootId: string | undefined) =>
      rootId ? (rootSchemas[rootId] ?? []) : rootSchemas["root-1"];

    const result = resolveDraftFallbackSchema(
      draftStep.id,
      [draftStep],
      () => undefined, // the anchor itself has no analyze entry yet
      getRootSourceSchema,
      { parentStepId: "anchor-in-root-2", rootId: "root-2" },
    );
    expect(result).toEqual([{ name: "root2_field", type: "string" }]);
  });
});
