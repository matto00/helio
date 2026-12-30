import { runStreamHarness } from "../test/runStreamHarness";

// HEL-2117: in prod the SPA (Firebase Hosting) and the API (Cloud Run) are different origins with no `/api` rewrite, so a
// bare root-relative `/api/...` fetch asks the SPA host and gets the HTML shell. The run stream and the `runs/latest`
// read must target `API_BASE_URL` (the joint read: `runReadBatch.origin.test.ts`).
jest.mock("../../../config/env", () => ({ API_BASE_URL: "https://api.example.test" }));

const h = runStreamHarness();

describe("pipelineRunFanout targets the API origin (HEL-2117)", () => {
  it("fetches runs/latest and run-events from API_BASE_URL", async () => {
    const urls: string[] = [];
    global.fetch = jest.fn((url: unknown) => {
      urls.push(String(url));
      return Promise.resolve({
        ok: false,
        status: 404,
        headers: { get: () => null },
        json: () => Promise.resolve({}),
      });
    }) as unknown as typeof fetch;

    h.watch("pipe-origin");
    await h.settled();

    expect(urls).toEqual([
      "https://api.example.test/api/run-events",
      "https://api.example.test/api/pipelines/pipe-origin/runs/latest",
    ]);
  });
});
