import type { RunStatusEventData } from "./usePipelineRunEvents";

/**
 * Reads an SSE body and calls `onEvent` for every well-formed `run-status` event, in order. Comment lines
 * (`:` heartbeats, HEL-1643) and other event names are ignored; malformed JSON is skipped.
 *
 * Resolves when the stream ends (`done`) or `onEvent` returns `true` (the caller is finished with the stream and
 * the reader is cancelled); rejects with the read error when the stream fails.
 */
export async function readRunStatusEvents(
  reader: ReadableStreamDefaultReader<Uint8Array>,
  onEvent: (event: RunStatusEventData) => boolean,
): Promise<void> {
  const decoder = new TextDecoder();
  let buffer = "";
  let currentEvent = "";

  while (true) {
    const { done, value } = await reader.read();
    if (done) return;

    buffer += decoder.decode(value, { stream: true });
    // SSE lines are delimited by \n; a blank line dispatches the event.
    const lines = buffer.split("\n");
    // Keep the last (potentially incomplete) line in the buffer.
    buffer = lines.pop() ?? "";

    for (const line of lines) {
      if (line.startsWith("event:")) {
        currentEvent = line.slice("event:".length).trim();
      } else if (line.startsWith("data:")) {
        const data = line.slice("data:".length).trim();
        if (currentEvent === "run-status") {
          let parsed: RunStatusEventData | null = null;
          try {
            parsed = JSON.parse(data) as RunStatusEventData;
          } catch {
            // Ignore malformed JSON in data field.
          }
          if (parsed && onEvent(parsed)) {
            void reader.cancel();
            return;
          }
        }
        currentEvent = "";
      } else if (line === "") {
        // Blank line -- event boundary; reset current event name.
        currentEvent = "";
      }
    }
  }
}
