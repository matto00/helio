import type { OutputRowsFilter } from "../../pipelines/services/outputService";

export function hasEq(filter?: OutputRowsFilter): boolean {
  return (filter?.ops ?? []).some((o) => o.op === "eq");
}
