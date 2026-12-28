// HEL-2288 (design.md D7): the age and the refresh of each source joined into a billed step's rows. Only root sources have
// a card, so this is the only place for them.

import { useSampleSourceNames } from "../../../sources/hooks/useSampleOffer";
import { SourceSampleLabel } from "../../../sources/ui/SourceSampleLabel";

export function JoinedSampleLines({
  pipelineId,
  sourceIds,
}: {
  pipelineId: string;
  sourceIds: readonly string[];
}) {
  const nameOf = useSampleSourceNames(pipelineId);
  if (sourceIds.length === 0) return null;
  return (
    <ul className="step-preview__joined">
      {sourceIds.map((id) => {
        const name = nameOf(id) ?? "the joined source";
        return (
          <li key={id} className="step-preview__joined-line">
            <span className="step-preview__joined-name">{nameOf(id) ?? "The joined source"}</span>
            <SourceSampleLabel sourceId={id} sourceName={name} pipelineId={pipelineId} />
          </li>
        );
      })}
    </ul>
  );
}
