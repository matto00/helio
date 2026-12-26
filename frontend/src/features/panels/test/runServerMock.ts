// HEL-2269: a stand-in for the two run endpoints whose ORDER a test controls. `runs/latest` answers from
// whatever the record holds at the moment it is asked; a `run-events` request stays pending until the test
// accepts it, and only events pushed on an accepted stream reach the client (no replay, as on the server).

export interface RunRecord {
  id: string;
  status: "succeeded" | "failed" | "dry_run" | "queued" | "running";
}

export interface RunStream {
  signal: AbortSignal | undefined;
  accept: () => void;
  refuse: () => void;
  push: (status: RunRecord["status"], runId?: string) => void;
  /** Ends the stream cleanly, with no terminal event. */
  close: () => void;
  /** Fails the stream mid-read. */
  drop: () => void;
}

/** A `runs/latest` read whose response has arrived but whose body is still being parsed: an abort cannot stop
 *  `json()` from resolving, so the client has to discard the answer itself. */
export interface HeldRead {
  signal: AbortSignal | undefined;
  answer: (record: RunRecord) => void;
}

export function createRunServer() {
  const encoder = new TextEncoder();
  const server = {
    record: null as RunRecord | null,
    /** When true, every `runs/latest` read fails with a network error. */
    latestFails: false,
    latestReads: 0,
    /** When true, a `runs/latest` read stays pending until the request is aborted. */
    latestHangs: false,
    /** When true, a `runs/latest` read is answered by the test, through `heldReads`. */
    latestHeld: false,
    heldReads: [] as HeldRead[],
    streams: [] as RunStream[],
    lastStream(): RunStream {
      return server.streams[server.streams.length - 1];
    },
    fetch: jest.fn(),
  };

  const abortError = () => Object.assign(new Error("aborted"), { name: "AbortError" });

  server.fetch.mockImplementation((url: unknown, init?: { signal?: AbortSignal }) => {
    const signal = init?.signal;
    if (String(url).includes("/runs/latest")) {
      server.latestReads += 1;
      if (server.latestFails) return Promise.reject(new Error("network down"));
      if (server.latestHangs) {
        return new Promise((_, reject) =>
          signal?.addEventListener("abort", () => reject(abortError())),
        );
      }
      if (server.latestHeld) {
        const body = new Promise<RunRecord>((answer) => server.heldReads.push({ signal, answer }));
        return Promise.resolve({ ok: true, status: 200, json: () => body } as Response);
      }
      const record = server.record;
      return Promise.resolve({
        ok: record !== null,
        status: record === null ? 404 : 200,
        json: () => Promise.resolve(record ?? {}),
      } as Response);
    }

    return new Promise<Response>((resolve, reject) => {
      signal?.addEventListener("abort", () => reject(abortError()));
      let controller: ReadableStreamDefaultController<Uint8Array> | null = null;
      const body = new ReadableStream<Uint8Array>({
        start(ctrl) {
          controller = ctrl;
        },
      });
      const answer = (ok: boolean) =>
        resolve({
          ok,
          status: ok ? 200 : 500,
          headers: { get: () => (ok ? "text/event-stream" : "application/json") },
          body,
        } as unknown as Response);
      server.streams.push({
        signal,
        accept: () => answer(true),
        refuse: () => answer(false),
        push: (status, runId) => {
          const data = JSON.stringify({ status, runId });
          controller?.enqueue(encoder.encode(`event: run-status\ndata: ${data}\n\n`));
        },
        close: () => controller?.close(),
        drop: () => controller?.error(new Error("connection lost")),
      });
    });
  });

  return server;
}
