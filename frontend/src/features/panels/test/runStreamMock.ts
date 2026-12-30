// HEL-2269 / HEL-2276: a stand-in for the run endpoints whose ORDER a test controls. A `POST /api/run-events` stays
// pending until the test accepts it; accepting sends the `latest-runs` snapshot from what the record holds THEN, and
// only events pushed on an accepted stream reach the client (no replay, as on the server). `runs/latest` answers the
// same record, for a page without the stream.

export type RunStatus = "succeeded" | "failed" | "dry_run" | "queued" | "running";

export interface RunRecord {
  id: string;
  status: RunStatus;
  /** When it finished, on the test's clock; default: when it was recorded. */
  at?: number;
}

export interface RunStream {
  ids: string[];
  signal: AbortSignal | undefined;
  /** `true` once the client has aborted the request. */
  aborted: () => boolean;
  accept: () => void;
  refuse: (status?: number, headers?: Record<string, string>) => void;
  push: (pipelineId: string, status: RunStatus, runId?: string) => void;
  raw: (text: string) => void;
  /** Ends the stream cleanly, with no event. */
  close: () => void;
  /** Fails the stream mid-read. */
  drop: () => void;
  /** Loses a pending request: no answer at all, as a refused or broken connection gives. */
  fail: () => void;
}

export function createRunStreamServer() {
  const encoder = new TextEncoder();
  const records = new Map<string, RunRecord[]>();
  const server = {
    streams: [] as RunStream[],
    latestReads: [] as string[],
    /** A server from before `finishedRuns`: `runs/latest` names only the newest run. */
    oldServer: false,
    fetch: jest.fn(),
    lastStream(): RunStream {
      return server.streams[server.streams.length - 1];
    },
    /** A run of `pipelineId`, newest last. */
    record(pipelineId: string, id: string, status: RunStatus = "succeeded", at = Date.now()) {
      records.set(pipelineId, [...(records.get(pipelineId) ?? []), { id, status, at }]);
    },
    /** A run recorded as queued or running ends; it keeps its place by start. */
    finish(pipelineId: string, id: string, status: RunStatus = "succeeded") {
      records.set(
        pipelineId,
        (records.get(pipelineId) ?? []).map((r) =>
          r.id === id ? { id, status, at: Date.now() } : r,
        ),
      );
    },
    forget(pipelineId: string) {
      records.delete(pipelineId);
    },
  };

  /** The newest succeeded and newest finished run, as the server picks them. */
  function latest(pipelineId: string) {
    const finished = (records.get(pipelineId) ?? []).filter(
      (r) => r.status !== "queued" && r.status !== "running",
    );
    const newest = (list: RunRecord[]) =>
      list.reduce<RunRecord | undefined>(
        (best, r) => (best === undefined || (r.at ?? 0) >= (best.at ?? 0) ? r : best),
        undefined,
      );
    const picked = [newest(finished.filter((r) => r.status === "succeeded")), newest(finished)];
    return [...new Set(picked.filter((r): r is RunRecord => r !== undefined))].map((r) => ({
      runId: r.id,
      status: r.status,
      ageMs: Date.now() - (r.at ?? 0),
    }));
  }

  const abortError = () => Object.assign(new Error("aborted"), { name: "AbortError" });

  server.fetch.mockImplementation(
    (url: unknown, init?: { signal?: AbortSignal; body?: string }) => {
      const signal = init?.signal;
      const read = /\/api\/pipelines\/([^/]+)\/runs\/latest$/.exec(String(url));
      if (read) {
        server.latestReads.push(read[1]);
        const all = records.get(read[1]) ?? [];
        const last = all[all.length - 1];
        return Promise.resolve({
          ok: last !== undefined,
          status: last === undefined ? 404 : 200,
          json: () =>
            Promise.resolve(
              last
                ? {
                    id: last.id,
                    status: last.status,
                    ...(server.oldServer ? {} : { finishedRuns: latest(read[1]) }),
                  }
                : {},
            ),
        } as Response);
      }
      if (!String(url).endsWith("/api/run-events")) {
        return Promise.reject(new Error(`unexpected request: ${String(url)}`));
      }
      return new Promise<Response>((resolve, reject) => {
        signal?.addEventListener("abort", () => reject(abortError()));
        let controller: ReadableStreamDefaultController<Uint8Array> | null = null;
        const body = new ReadableStream<Uint8Array>({
          start(ctrl) {
            controller = ctrl;
          },
        });
        const raw = (text: string) => controller?.enqueue(encoder.encode(text));
        const frame = (event: string, data: unknown) =>
          raw(`event: ${event}\ndata: ${JSON.stringify(data)}\n\n`);
        const respond = (status: number, headers: Record<string, string>) =>
          resolve({
            ok: status < 300,
            status,
            headers: {
              get: (name: string) => headers[name.toLowerCase()] ?? null,
            },
            body,
          } as unknown as Response);
        const ids = (JSON.parse(init?.body ?? "{}") as { pipelineIds: string[] }).pipelineIds;
        server.streams.push({
          ids,
          signal,
          aborted: () => signal?.aborted === true,
          accept: () => {
            respond(200, { "content-type": "text/event-stream" });
            raw(":\n\n");
            frame("latest-runs", {
              pipelines: ids.map((pipelineId) => ({ pipelineId, runs: latest(pipelineId) })),
            });
          },
          refuse: (status = 500, headers = {}) =>
            respond(status, {
              "content-type": "application/json",
              ...Object.fromEntries(Object.entries(headers).map(([k, v]) => [k.toLowerCase(), v])),
            }),
          push: (pipelineId, status, runId) => frame("run-status", { pipelineId, status, runId }),
          raw,
          close: () => controller?.close(),
          drop: () => controller?.error(new Error("connection lost")),
          fail: () => reject(new TypeError("Failed to fetch")),
        });
      });
    },
  );

  return server;
}
