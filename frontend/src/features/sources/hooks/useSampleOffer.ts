import { useCallback, useId } from "react";

import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { useBilledSourceIds } from "../../pipelines/state/billedSources";
import { fetchSourceSample } from "../state/sourceSamplesSlice";

/** HEL-2288 (design.md D7): a source's name on this page, or `undefined` when the caller cannot see it. */
export function useSampleSourceNames(pipelineId: string): (sourceId: string) => string | undefined {
  // A store without these slices (a component test's store) knows no names.
  const roots = useAppSelector((state) =>
    state.pipelines?.currentPipeline?.id === pipelineId
      ? state.pipelines.currentPipeline.roots
      : undefined,
  );
  const items = useAppSelector((state) => state.sources?.items);
  return useCallback(
    (sourceId: string) =>
      roots?.find((r) => r.dataSourceId === sourceId)?.dataSourceName ??
      items?.find((s) => s.id === sourceId)?.name,
    [roots, items],
  );
}

export interface SampleOffer {
  /** The button's text, which is also its accessible name. */
  label: string;
  reading: boolean;
  /** The server's curated messages of the sources whose last read failed. */
  errors: string[];
  /** This button was the one pressed for a failed read, so its message is announced. */
  announce: boolean;
  /** One request for each offered source that is not already being read. */
  load: () => void;
}

/** HEL-2288: the offer to read the samples of `sourceIds`. */
export function useSampleOffer(pipelineId: string, sourceIds: readonly string[]): SampleOffer {
  const dispatch = useAppDispatch();
  const billed = useBilledSourceIds(pipelineId);
  const nameOf = useSampleSourceNames(pipelineId);
  const entries = useAppSelector((state) => state.sourceSamples.entries);

  const reading = sourceIds.some((id) => entries[id]?.status === "loading");
  const errors = sourceIds.flatMap((id) => {
    const entry = entries[id];
    return entry?.status === "error" && entry.error ? [entry.error] : [];
  });
  const name = sourceIds.length === 1 ? (nameOf(sourceIds[0]) ?? "the joined source") : undefined;
  const label = reading
    ? `Reading ${name ?? `${sourceIds.length} sources`}…`
    : name !== undefined
      ? `Read a sample of ${name}`
      : `Read samples of ${sourceIds.length} sources`;

  // Several places offer the same read; only the one that was pressed announces how it went.
  const announcer = useId();
  const announce = sourceIds.some((id) => entries[id]?.announcer === announcer);

  const load = useCallback(() => {
    for (const sourceId of sourceIds) {
      const arg = { sourceId, pipelineId, force: true, load: billed.has(sourceId), announcer };
      void dispatch(fetchSourceSample(arg));
    }
  }, [dispatch, sourceIds, pipelineId, billed, announcer]);

  return { label, reading, errors: [...new Set(errors)], announce, load };
}
