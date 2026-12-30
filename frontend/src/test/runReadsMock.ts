// HEL-2276: a stand-in for `POST /api/run-reads` that a test answers or refuses.

import type { RunRead } from "../services/runReadBatch";

export interface RunReadsRequest {
  url: string;
  init: RequestInit;
  reads: RunRead[];
  signal: AbortSignal | undefined;
  /** `[index, status, body]` lines, then the end of the answer. */
  answer: (lines: [number, number, unknown][]) => void;
  refuse: (status: number, retryAfterSeconds?: number) => void;
}

export function createRunReadsMock() {
  const encoder = new TextEncoder();
  const server = {
    requests: [] as RunReadsRequest[],
    fetch: jest.fn(),
  };
  server.fetch.mockImplementation((url: unknown, init: RequestInit) => {
    const signal = init.signal ?? undefined;
    return new Promise<Response>((resolve, reject) => {
      signal?.addEventListener("abort", () =>
        reject(Object.assign(new Error("aborted"), { name: "AbortError" })),
      );
      const respond = (status: number, headers: Record<string, string>, lines: string) =>
        resolve({
          ok: status < 300,
          status,
          headers: { get: (name: string) => headers[name] ?? null },
          body: new ReadableStream<Uint8Array>({
            start(ctrl) {
              ctrl.enqueue(encoder.encode(lines));
              ctrl.close();
            },
          }),
        } as unknown as Response);
      server.requests.push({
        url: String(url),
        init,
        reads: (JSON.parse(String(init.body)) as { reads: RunRead[] }).reads,
        signal,
        answer: (lines) =>
          respond(
            200,
            {},
            lines
              .map(([index, status, body]) => `${JSON.stringify({ index, status, body })}\n`)
              .join(""),
          ),
        refuse: (status, seconds) =>
          respond(status, seconds === undefined ? {} : { "Retry-After": String(seconds) }, ""),
      });
    });
  });
  return server;
}
