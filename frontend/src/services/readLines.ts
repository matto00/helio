/** Calls `onLine` for every newline-ended line of `body` as it arrives (empty lines included). */
export async function readLines(
  body: ReadableStream<Uint8Array>,
  onLine: (line: string) => void,
  onBytes?: () => void,
): Promise<void> {
  const reader = body.getReader();
  const decoder = new TextDecoder();
  let buffer = "";
  for (;;) {
    const { done, value } = await reader.read();
    if (done) return;
    onBytes?.();
    buffer += decoder.decode(value, { stream: true });
    const lines = buffer.split("\n");
    buffer = lines.pop() ?? "";
    for (const line of lines) onLine(line);
  }
}
