// HEL-2288 (design.md D7): the place where rows of a billed source would be, before anyone has asked for the read.

import { Database } from "lucide-react";
import type { RefObject } from "react";

import { EmptyState } from "../../../shared/ui/EmptyState";
import type { NodeSample } from "../../pipelines/state/nodeSample";
import { useBilledSourceIds } from "../../pipelines/state/billedSources";
import { useSampleSourceNames } from "../hooks/useSampleOffer";
import { SampleReadButton, VIEWER_SAMPLE_TEXT } from "./SampleReadButton";
import "./SampleNotLoaded.css";

interface SampleNotLoadedProps {
  pipelineId: string;
  sample: NodeSample;
  /** "This step's own rows ..." only makes sense where the rows of a step are shown. */
  forStep?: boolean;
  focusRef?: RefObject<HTMLElement | null>;
}

export function SampleNotLoaded({ pipelineId, sample, forStep, focusRef }: SampleNotLoadedProps) {
  const billed = useBilledSourceIds(pipelineId);
  const nameOf = useSampleSourceNames(pipelineId);
  const billedOffer = sample.offer.filter((id) => billed.has(id));
  const named = (id: string) => nameOf(id) ?? "The joined source";
  // A viewer is offered nothing, but is still told which source holds the rows back.
  const billedIds =
    billedOffer.length > 0
      ? billedOffer
      : [...sample.reads.rootSourceIds, ...sample.reads.joinedSourceIds].filter((id) =>
          billed.has(id),
        );

  // Only a free source is on offer: it failed, or it is being read again after a press.
  const onlyFree = sample.offer.length > 0 && billedOffer.length === 0;
  const freeNames = sample.offer.map(named).join(", ");
  const retrying = onlyFree && sample.state === "loading";
  const sentences = onlyFree
    ? [
        retrying
          ? `The sample of ${freeNames} is being read again.`
          : `The sample of ${freeNames} could not be read.`,
      ]
    : [
        billedIds.length === 1
          ? `${named(billedIds[0])} bills for every read, so Helio reads it only when you ask. One sample is used for every step.`
          : "These sources bill for every read, so Helio reads them only when you ask. One sample of each is used for every step.",
      ];
  if (forStep && sample.ai) sentences.push("This step's own rows are shown only after a run.");
  if (forStep && !onlyFree && sample.billedJoin)
    sentences.push(
      "If the joined source has more than 1,000 rows, this step's rows are shown only after a run.",
    );
  if (!sample.canLoad) sentences.push(VIEWER_SAMPLE_TEXT);

  return (
    <div className="sample-not-loaded">
      <EmptyState
        variant="sidebar"
        icon={<Database />}
        title={retrying ? "Loading sample" : onlyFree ? "Sample unavailable" : "Sample not loaded"}
        description={sentences.join(" ")}
      />
      {sample.canLoad && sample.offer.length > 0 && (
        <SampleReadButton pipelineId={pipelineId} sourceIds={sample.offer} focusRef={focusRef} />
      )}
    </div>
  );
}
