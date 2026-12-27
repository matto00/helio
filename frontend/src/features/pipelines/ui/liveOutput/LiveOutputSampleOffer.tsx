// HEL-2288 (design.md D7): under the live Output of a billed node, one line and the button that reads the source. The rows
// above it are the last run's.

import type { RefObject } from "react";

import { SampleReadButton, VIEWER_SAMPLE_TEXT } from "../../../sources/ui/SampleReadButton";
import { NO_SAMPLE_COPY, tooLargeJoinCopy } from "../../state/draftViewText";
import type { NodeSample } from "../../state/nodeSample";

/** Why a billed node's rows need a run, when no button can change that. */
export function billedRunNote(
  sample: NodeSample | undefined,
  nameOf: (sourceId: string) => string | undefined,
): string | null {
  if (sample?.state === "noSample") return NO_SAMPLE_COPY;
  if (sample?.state === "tooLargeJoin") {
    return tooLargeJoinCopy(nameOf(sample.tooLargeSourceId ?? "") ?? "The joined source");
  }
  return null;
}

/** A billed node whose Output no run has saved rows for: what to do about it, in words the caller can act on. */
export function noSavedDataText(canEdit: boolean, hasDraft: boolean): string {
  if (!canEdit) return "No saved data yet.";
  return `No saved data yet. ${hasDraft ? "Save & run" : "Run the pipeline"} to populate it.`;
}

export function LiveOutputSampleOffer({
  pipelineId,
  sample,
  focusRef,
}: {
  pipelineId: string;
  sample: NodeSample;
  focusRef: RefObject<HTMLElement | null>;
}) {
  const waiting =
    sample.state === "waiting" || sample.state === "failed" || sample.offer.length > 0;
  if (!waiting) return null;
  return (
    <div className="live-output__sample">
      <p className="live-output__note">
        {sample.state === "failed" ? "Sample unavailable." : "Sample not loaded."}
        {!sample.canLoad && ` ${VIEWER_SAMPLE_TEXT}`}
      </p>
      {sample.canLoad && sample.offer.length > 0 && (
        <SampleReadButton pipelineId={pipelineId} sourceIds={sample.offer} focusRef={focusRef} />
      )}
    </div>
  );
}
