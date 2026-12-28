// HEL-2288 (design.md D7): what the Output editor's preview shows instead of rows when the node's billed source has no
// usable sample.

import type { RefObject } from "react";

import { useSampleSourceNames } from "../../../sources/hooks/useSampleOffer";
import { SampleNotLoaded } from "../../../sources/ui/SampleNotLoaded";
import type { NodeSample } from "../../state/nodeSample";
import { billedRunNote } from "../liveOutput/LiveOutputSampleOffer";

/** Whether the preview has something to say instead of rows. */
export function replacesPreview(sample: NodeSample): boolean {
  return sample.offer.length > 0 || (sample.state !== "ready" && sample.state !== "loading");
}

export function BilledPreviewNotice({
  pipelineId,
  sample,
  focusRef,
}: {
  pipelineId: string;
  sample: NodeSample;
  focusRef: RefObject<HTMLElement | null>;
}) {
  const nameOf = useSampleSourceNames(pipelineId);
  const runNote = billedRunNote(sample, nameOf);
  return runNote === null ? (
    <SampleNotLoaded pipelineId={pipelineId} sample={sample} focusRef={focusRef} />
  ) : (
    <p className="output-editor-sheet__field-hint">{runNote}</p>
  );
}
