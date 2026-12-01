// Shared fixtures for LiveOutputColumn tests that need only the column's inputs (HEL-1905): an Output, the column props
// built from a list of Outputs, and the pick holder the layout stands in for. The mocks stay in each test file.

import { useState } from "react";

import { int, type Frame } from "../../evaluator";
import type { usePipelineDraftPresentation } from "../../hooks/usePipelineDraftPresentation";
import type { OutputPick } from "../../state/liveOutput/resolveDisplayedOutput";
import type { Output } from "../../types/output";
import type { PipelinePageState } from "../spine/PipelineSpineLayout";
import { LiveOutputColumn } from "./LiveOutputColumn";

const SCHEMA = [
  { name: "date", type: "string" },
  { name: "amount", type: "integer" },
];

export const makeOutput = (over: Partial<Output>): Output => ({
  id: "o1",
  pipelineId: "p1",
  nodeStepId: "s1",
  ownerId: "u",
  name: "Total",
  kind: "metric",
  config: { aggregation: { value: "amount", agg: "sum" } },
  schema: SCHEMA,
  createdAt: "",
  updatedAt: "",
  ...over,
});

const BASE: Frame = [
  { date: "a", amount: int(10) },
  { date: "b", amount: int(20) },
];

/** The column's page/presentation/selection inputs for a draft whose Outputs are `outputs`. */
export function columnParts(outputs: Output[], selectedStepId: string | null = "s1") {
  const page = {
    id: "p1",
    roots: [],
    allOutputs: outputs,
    draftOutputs: outputs,
    runStatus: null,
    runIsDry: false,
    canEdit: true,
  } as unknown as PipelinePageState;
  const presentation = {
    hasDraft: false,
    frames: {
      views: null,
      baseRows: new Map([
        ["s1", BASE],
        ["s2", BASE],
      ]),
      rootRows: new Map(),
      sampleTruncated: false,
    },
  } as unknown as ReturnType<typeof usePipelineDraftPresentation>;
  return { page, presentation, selectedStepId };
}

// The pick is held by the layout in the app (HEL-1705); this stands in for it, keeping state across a rerender.
export function PickHolder(
  props: Omit<React.ComponentProps<typeof LiveOutputColumn>, "pick" | "onPick">,
) {
  const [pick, setPick] = useState<OutputPick | null>(null);
  return <LiveOutputColumn {...props} pick={pick} onPick={setPick} />;
}
