import { subscribeToPipelineSucceeded } from "./pipelineRunFanout";

// HEL-2117 (design Decision 4): the base is configured WITH a trailing slash. This mock never strips, so only the
// production strip in `config/apiOrigin.ts` can turn `https://api.example.test/` + `/api/...` into a single-slash URL.
// Its own file so the static mock is independent of test order.
jest.mock("../../../config/env", () => ({ API_BASE_URL: "https://api.example.test/" }));

describe("pipelineRunFanout with a trailing-slash API_BASE_URL (HEL-2117)", () => {
  const realFetch = global.fetch;
  afterEach(() => {
    global.fetch = realFetch;
  });

  it("never produces a double slash in the run-events URL", async () => {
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

    const unsubscribe = subscribeToPipelineSucceeded("pipe-slash", jest.fn());
    await new Promise((resolve) => setTimeout(resolve, 20));
    unsubscribe();

    expect(urls).toContain("https://api.example.test/api/pipelines/pipe-slash/run-events");
  });
});
