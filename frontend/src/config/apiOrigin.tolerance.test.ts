import { apiOrigin } from "./apiOrigin";

// HEL-2117: some tests mock `config/env` with a factory that omits `API_BASE_URL` (ConnectMcpPage.test.tsx,
// commandRegistry.test.ts) yet still load `httpClient`, which calls `apiOrigin()` at import. It must return "" instead of
// throwing. Own file so this static mock is independent of the other apiOrigin tests.
jest.mock("../config/env", () => ({ MCP_ORIGIN: "https://mcp.test" }));

describe("apiOrigin under a config/env mock without API_BASE_URL", () => {
  it("returns an empty string", () => {
    expect(apiOrigin()).toBe("");
  });
});
