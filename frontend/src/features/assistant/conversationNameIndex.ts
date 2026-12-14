// HEL-2041 D3 -- one name index per transcript: every object a tool result revealed (a find hit, a looked-up detail, a
// proposal or patch-set echo), with the loaded workspace slices as a best-effort fallback.
import {
  createNameIndex,
  entriesFromToolResult,
  mergeNameIndexes,
  type NameEntry,
  type NameIndex,
} from "../../shared/resourceNames";
import type { ClaudeToolMessageDto } from "./types";

/** The index of a transcript's tool results, merged over `fallback` (the store's index) which only fills gaps. */
export function buildConversationNameIndex(
  transcript: ClaudeToolMessageDto[] | undefined,
  fallback: NameIndex,
): NameIndex {
  if (transcript === undefined) return fallback;
  const calls = new Map<string, { name: string; input: unknown }>();
  const entries: NameEntry[] = [];
  for (const turn of transcript) {
    for (const block of turn.content) {
      if (block.blockType === "tool_use")
        calls.set(block.id, { name: block.name, input: block.input });
      if (block.blockType !== "tool_result" || block.isError) continue;
      const call = calls.get(block.toolUseId);
      if (call === undefined) continue;
      try {
        entries.push(...entriesFromToolResult(call.name, call.input, JSON.parse(block.content)));
      } catch {
        // A result that is not JSON names nothing.
      }
    }
  }
  return mergeNameIndexes(createNameIndex(entries), fallback);
}
