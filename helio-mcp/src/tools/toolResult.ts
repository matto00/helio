/** Shared result helpers of the read tools: one pretty-printed JSON text block, and the error conversion. */

import type { CallToolResult } from "@modelcontextprotocol/sdk/types.js";
import { HelioApiError } from "../httpClient.js";

/** Serialize any value as a single pretty-printed JSON text block. */
export function jsonResult(value: unknown): CallToolResult {
  return { content: [{ type: "text", text: JSON.stringify(value, null, 2) }] };
}

/** A tool error result from a thrown Helio/other error. */
export function errorResult(err: unknown): CallToolResult {
  const message =
    err instanceof HelioApiError
      ? `${err.name} (status ${err.status}) for ${err.url}: ${err.message}`
      : `${(err as Error)?.name ?? "Error"}: ${(err as Error)?.message ?? String(err)}`;
  return { content: [{ type: "text", text: message }], isError: true };
}

/** Run a producer, converting Helio/other errors into an MCP tool error. */
export async function guarded(produce: () => Promise<unknown>): Promise<CallToolResult> {
  try {
    return jsonResult(await produce());
  } catch (err) {
    return errorResult(err);
  }
}

/** Like `guarded`, for a producer that already serialized its exact final text (a size-bounded response). */
export async function guardedText(produce: () => Promise<string>): Promise<CallToolResult> {
  try {
    return { content: [{ type: "text", text: await produce() }] };
  } catch (err) {
    return errorResult(err);
  }
}
