// HEL-2288 (design.md D5): the one gate in front of every Output and unsaved-step preview request. A node that reads a source
// billed per read is never asked for; the server would refuse it anyway.

import type { RootState } from "../../../store/store";
import { billedNodeReads } from "./billedNodes";
import { selectBilledSourceIds } from "./billedSources";

export interface PreviewNode {
  nodeStepId?: string;
  rootId?: string;
}

/** Whether a preview of this node would read a billed source, judged over the saved pipeline. A step the store does not
 *  hold is let through: the server decides, and it reads nothing unasked. */
export function previewReadsBilled(
  state: RootState,
  pipelineId: string,
  node: PreviewNode,
): boolean {
  const billed = selectBilledSourceIds(state, pipelineId);
  if (billed.size === 0) return false;
  const roots = state.pipelines.currentPipeline?.roots ?? [];
  const steps = state.pipelines.steps?.[pipelineId] ?? [];
  const nodeId = node.nodeStepId ?? node.rootId ?? roots[0]?.id;
  return nodeId !== undefined && billedNodeReads(roots, steps, billed).has(nodeId);
}

/** The node of a stored Output; `undefined` when the store does not hold it. */
export function outputNode(
  state: RootState,
  pipelineId: string,
  outputId: string,
): PreviewNode | undefined {
  const output = state.outputs.byPipeline[pipelineId]?.find((o) => o.id === outputId);
  return output === undefined
    ? undefined
    : { nodeStepId: output.nodeStepId, rootId: output.rootId };
}
