import type { TestConnectionResult } from "./dataSourceServiceCreate";

/** HEL-1025: the one place a failed connection test becomes user-facing text, so the inline affordance (>= 1100px),
 *  the folded-menu toast (< 1100px) and the Add Source form show the same words. A failed result carries the
 *  server's readable message; with none, one generic line. No result at all means the request itself threw. */
export function connectionTestErrorText(result: TestConnectionResult | undefined): string {
  if (result === undefined) return "The connection test could not run. Try again.";
  return result.error ?? "The connection test failed.";
}
