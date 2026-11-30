/** HEL-1163 -- the HTTP entry point hands HELIO_API_TIMEOUT_SECONDS to each per-request client. */
import * as httpClientModule from "./httpClient.js";
import { INIT, fullFlow, mcpPost, startBackend, startMcp } from "./testing/httpHarness.js";

jest.mock("./httpClient.js", () => {
  const actual = jest.requireActual<typeof import("./httpClient.js")>("./httpClient.js");
  return {
    ...actual,
    HelioHttpClient: jest.fn((...args: ConstructorParameters<typeof actual.HelioHttpClient>) =>
      Reflect.construct(actual.HelioHttpClient, args),
    ),
  };
});

jest.setTimeout(20_000);

it("builds the per-request client with the configured apiTimeoutSeconds", async () => {
  const backend = await startBackend();
  backend.pats.set("helio_pat_alice", "live");
  const mcp = await startMcp(backend, { HELIO_API_TIMEOUT_SECONDS: "77" });
  try {
    const { accessToken } = await fullFlow(mcp, "helio_pat_alice");
    const constructed = jest.mocked(httpClientModule.HelioHttpClient);
    constructed.mockClear();
    const res = await mcpPost(mcp, accessToken, INIT);
    expect(res.status).toBe(200);
    expect(constructed).toHaveBeenCalledTimes(1);
    expect(constructed.mock.calls[0]?.[0]).toMatchObject({ requestTimeoutSeconds: 77 });
  } finally {
    await mcp.close();
    await backend.close();
  }
});
