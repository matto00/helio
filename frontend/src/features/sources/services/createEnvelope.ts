// HEL-2240: a create or config-edit answer carries the column list once, in `inferredSchema.fields`, with `source.inferredSchema` empty.
// Callers read the list from the source, so the service layer puts it back.

import type { DataSource, InferredField } from "../types/dataSource";

interface CreateEnvelope {
  source: DataSource;
  inferredSchema?: { fields: InferredField[] };
}

/** An answer with no `inferredSchema`, or whose source still has its own list (an older backend), is returned as is. */
export function withSourceColumns<T extends CreateEnvelope>(answer: T): T {
  const { source, inferredSchema } = answer;
  if (!inferredSchema || source.inferredSchema.length > 0) return answer;
  return { ...answer, source: { ...source, inferredSchema: inferredSchema.fields } };
}
