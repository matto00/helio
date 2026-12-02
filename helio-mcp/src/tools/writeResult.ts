/**
 * The `jsonResult`/`guarded` result helpers of the write tools, split from `write.ts` (HEL-1945). Same-named
 * helpers in other tool modules are deliberately NOT merged with these.
 */

import type { CallToolResult } from "@modelcontextprotocol/sdk/types.js";
import { HelioApiError } from "../httpClient.js";
import { layoutConflictResult } from "./layoutConflict.js";

export function jsonResult(value: unknown): CallToolResult {
  return { content: [{ type: "text", text: JSON.stringify(value, null, 2) }] };
}

export async function guarded(produce: () => Promise<unknown>): Promise<CallToolResult> {
  try {
    return jsonResult(await produce());
  } catch (err) {
    const conflict = layoutConflictResult(err);
    if (conflict) return conflict;
    const message =
      err instanceof HelioApiError
        ? `${err.name} (status ${err.status}) for ${err.url}: ${err.message}`
        : `${(err as Error)?.name ?? "Error"}: ${(err as Error)?.message ?? String(err)}`;
    return { content: [{ type: "text", text: message }], isError: true };
  }
}
