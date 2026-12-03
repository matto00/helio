/** HEL-1960 -- a network failure reads correctly for a production user, not only a local developer. */
import { HelioApiError, HelioHttpClient } from "./httpClient.js";
import type { HelioConfig } from "./config.js";

async function failureFor(baseUrl: string): Promise<HelioApiError> {
  const client = new HelioHttpClient({ baseUrl, pat: "pat-abc" } as HelioConfig, {
    fetchImpl: (() => Promise.reject(new TypeError("fetch failed"))) as never,
    sleep: () => Promise.resolve(),
    warn: () => undefined,
  });
  return (await client.get("/api/x").catch((e: unknown) => e)) as HelioApiError;
}

describe("connection failure message", () => {
  it("names the URL, HELIO_API_BASE_URL and the network, and does not stop at 'Is it running?'", async () => {
    const err = await failureFor("https://api.helioapp.dev");
    expect(err.message).toContain("https://api.helioapp.dev");
    expect(err.message).toContain("HELIO_API_BASE_URL");
    expect(err.message).toContain("network");
    expect(err.message).toContain("local backend");
    expect(err.message).not.toContain("Is it running?");
  });

  it("does not suggest the PAT (a reachable server answers a bad PAT with 401)", async () => {
    const err = await failureFor("https://api.helioapp.dev");
    expect(err.message).not.toMatch(/PAT|token/i);
  });
});
