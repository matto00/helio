/**
 * HEL-1925 seam: the completion URL helio-mcp mints is the one the web client reads. The shared fixture
 * `shared-test-fixtures/connectors/completion-url.json` is asserted here against the REAL `createPendingConnector`
 * and by `ConnectorCompletionPage.test.tsx` against the real page. The token carries `+`, `/` and `=` so a missing
 * or wrong encoding on either side breaks the round trip.
 */

import { readFileSync } from "node:fs";
import path from "node:path";
import { HelioApi } from "./helioApi.js";
import type { HelioHttpClient } from "./httpClient.js";

const fixture = JSON.parse(
  readFileSync(
    path.resolve(__dirname, "../../shared-test-fixtures/connectors/completion-url.json"),
    "utf8",
  ),
) as { token: string; completionUrl: string };

function apiReturningToken(token: string): HelioApi {
  const http = {
    post: async () => ({
      connectorId: "conn-1",
      token,
      expiresAt: "2026-01-01T01:00:00Z",
    }),
  } as unknown as HelioHttpClient;
  return new HelioApi(http);
}

describe("createPendingConnector completionUrl (HEL-1925 seam)", () => {
  it("mints exactly the fixture URL for the fixture token", async () => {
    const result = await apiReturningToken(fixture.token).createPendingConnector({
      name: "n",
      kind: "rest_api",
      baseUrl: "https://example.invalid",
      authType: "bearer",
    });
    expect(result.completionUrl).toBe(fixture.completionUrl);
  });

  it("puts the token only in the fragment: no query string at all", async () => {
    const result = await apiReturningToken(fixture.token).createPendingConnector({
      name: "n",
      kind: "rest_api",
      baseUrl: "https://example.invalid",
      authType: "bearer",
    });
    expect(result.completionUrl).not.toContain("?");
    expect(result.completionUrl.startsWith("/connectors/complete#token=")).toBe(true);
  });
});
