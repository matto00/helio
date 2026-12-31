// HEL-2043 — which Output objects a refresh delivered, and the one place that copies an Output without losing that.

import type { Output } from "../../pipelines/types/output";

/** HEL-2043: the Outputs a refresh (an apply or an Undo) delivered, by identity, each with its own increasing number. A table is
 *  handed the number of the Output it renders: a change of it means "the saved config just arrived by a refresh" (adopt it per
 *  field, never write it), and it does not stay true afterwards. 0 for anything not delivered by a refresh. */
const refreshDelivered = new WeakMap<object, number>();
let refreshCounter = 0;
export function markRefreshDelivered(output: Output): void {
  if (!refreshDelivered.has(output)) refreshDelivered.set(output, ++refreshCounter);
}
export function refreshSeqOf(output: object | null | undefined): number {
  return (output != null && refreshDelivered.get(output)) || 0;
}

/** `shown` with `schema`, and nothing else changed: its config is the same object (a table's unsaved settings live on
 *  top of it), and it keeps its refresh number, so it is not adopted as a newly saved config. */
export function withSchema(shown: Output, schema: Output["schema"]): Output {
  if (JSON.stringify(shown.schema) === JSON.stringify(schema)) return shown;
  const next = { ...shown, schema };
  const seq = refreshDelivered.get(shown);
  if (seq !== undefined) refreshDelivered.set(next, seq);
  return next;
}
