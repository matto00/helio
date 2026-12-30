import { readLines } from "./readLines";

// HEL-2276: a chunk can end in the middle of a character (a name with an accent in a joint read's body).

it("joins a character split over two chunks", async () => {
  const bytes = new TextEncoder().encode('{"name":"Zoë 中"}\n');
  const chunks = [bytes.slice(0, 12), bytes.slice(12, 15), bytes.slice(15)];
  const body = new ReadableStream<Uint8Array>({
    start(controller) {
      chunks.forEach((chunk) => controller.enqueue(chunk));
      controller.close();
    },
  });
  const lines: string[] = [];
  await readLines(body, (line) => lines.push(line));
  expect(lines).toEqual(['{"name":"Zoë 中"}']);
});
