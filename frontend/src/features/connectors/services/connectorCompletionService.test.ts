import { readFileSync } from "node:fs";
import { resolve } from "node:path";

import { httpClient } from "../../../services/httpClient";
import { getPendingConnectorAuthShape } from "./connectorCompletionService";

// HEL-1010 seam test: the lookup the web client sends must equal the shared request fixture the backend spec
// (`ConnectorCompletionLookupApiSpec`) posts to the real route -- a POST to the lookup path with the token in the body
// and NO query string, so the completion token never lands in a request URI.

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn() },
}));
const http = jest.mocked(httpClient);

const fixture = JSON.parse(
  readFileSync(
    resolve(
      __dirname,
      "../../../../../shared-test-fixtures/connectors/completion-lookup-request.json",
    ),
    "utf8",
  ),
) as { method: string; path: string; body: { token: string } };

beforeEach(() => jest.resetAllMocks());

describe("getPendingConnectorAuthShape", () => {
  it("sends exactly the shared fixture request: POST, path without a query, token in the body only", async () => {
    http.post.mockResolvedValue({ data: { authType: "bearer" } });
    const shape = await getPendingConnectorAuthShape(fixture.body.token);

    expect(shape).toEqual({ authType: "bearer" });
    expect(fixture.method).toBe("POST");
    expect(http.get).not.toHaveBeenCalled();
    expect(http.post).toHaveBeenCalledTimes(1);
    expect(http.post).toHaveBeenCalledWith(fixture.path, fixture.body);
    const [url, , config] = http.post.mock.calls[0];
    expect(url).not.toContain("?");
    expect(url).not.toContain(fixture.body.token);
    // No axios `params` either (those serialise into the query string).
    expect(config).toBeUndefined();
  });
});
