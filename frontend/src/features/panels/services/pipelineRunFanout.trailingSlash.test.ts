import { runStreamHarness } from "../test/runStreamHarness";

// HEL-2117 (design Decision 4): the base is configured WITH a trailing slash. This mock never strips, so only the
// production strip in `config/apiOrigin.ts` can turn `https://api.example.test/` + `/api/...` into a single-slash URL.
// Its own file so the static mock is independent of test order.
jest.mock("../../../config/env", () => ({ API_BASE_URL: "https://api.example.test/" }));

const h = runStreamHarness();

describe("pipelineRunFanout with a trailing-slash API_BASE_URL (HEL-2117)", () => {
  it("never produces a double slash in the run-events URL", async () => {
    h.watch("pipe-slash");
    await h.settled();

    expect(h.server.fetch.mock.calls[0][0]).toBe("https://api.example.test/api/run-events");
  });
});
