import { subscribeToPipelineSucceeded } from "./pipelineRunFanout";

// HEL-2117: in prod the SPA (Firebase Hosting) and the API (Cloud Run) are different origins with no `/api` rewrite, so a
// bare root-relative `/api/...` fetch asks the SPA host and gets the HTML shell. Both fanout fetches (the `runs/latest`
// reconcile and the `run-events` stream) must target `API_BASE_URL`.
jest.mock("../../../config/env", () => ({ API_BASE_URL: "https://api.example.test" }));

describe("pipelineRunFanout targets the API origin (HEL-2117)", () => {
  const realFetch = global.fetch;
  afterEach(() => {
    global.fetch = realFetch;
  });

  it("fetches runs/latest and run-events from API_BASE_URL", async () => {
    const urls: string[] = [];
    global.fetch = jest.fn((url: unknown) => {
      urls.push(String(url));
      if (String(url).includes("/runs/latest")) {
        return Promise.resolve({
          ok: false,
          status: 404,
          json: () => Promise.resolve({}),
        } as Response);
      }
      return Promise.resolve({
        ok: true,
        status: 200,
        headers: { get: () => "text/event-stream" },
        body: new ReadableStream<Uint8Array>({ start: () => undefined }),
      } as unknown as Response);
    }) as unknown as typeof fetch;

    const unsubscribe = subscribeToPipelineSucceeded("pipe-origin", jest.fn());
    await new Promise((resolve) => setTimeout(resolve, 20));
    unsubscribe();

    // HEL-2269: a first connect reads runs/latest on both sides of opening the stream.
    expect(urls).toEqual([
      "https://api.example.test/api/pipelines/pipe-origin/runs/latest",
      "https://api.example.test/api/pipelines/pipe-origin/run-events",
      "https://api.example.test/api/pipelines/pipe-origin/runs/latest",
    ]);
  });
});
