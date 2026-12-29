// HEL-2275 D9/D10: what an agent can do with an OAuth sign-in Connector, and what it sees of one.

import { HelioApi } from "../helioApi.js";
import type { HelioHttpClient } from "../httpClient.js";
import { createConnectorHandler } from "./connectorHandlers.js";
import { createConnectorSchema } from "./connectorSchema.js";

const block = {
  authorizationUrl: "https://auth.vendor.example/authorize",
  tokenUrl: "https://login.vendor.example/token",
  clientId: "billing-reader",
};

const input = {
  name: "vendor",
  baseUrl: "https://api.vendor.example",
  authType: "oauth2_authorization_code",
  authorizationCode: block,
};

function api(response: unknown): { api: HelioApi; sent: unknown[] } {
  const sent: unknown[] = [];
  const http = {
    get: () => Promise.resolve(response),
    post: (_path: string, body: unknown) => {
      sent.push(body);
      return Promise.resolve(response);
    },
  } as unknown as HelioHttpClient;
  return { api: new HelioApi(http), sent };
}

describe("create_connector for a sign-in Connector", () => {
  it("has no place for a secret in the block", () => {
    expect(createConnectorSchema.safeParse(input).success).toBe(true);
    const withSecret = { ...input, authorizationCode: { ...block, clientSecret: "fake" } };
    expect(createConnectorSchema.safeParse(withSecret).success).toBe(false);
  });

  it("sends the public parts only and says the owner still has to sign in", async () => {
    const { api: client, sent } = api({ connectorId: "c1", token: "t", expiresAt: "later" });
    const result = await createConnectorHandler(client, input);
    expect(sent).toEqual([{ ...input, kind: "rest_api" }]);
    expect(JSON.stringify(result.content)).toContain("still has to sign in");
  });

  it("refuses the block with any other authType before any call", async () => {
    const { api: client, sent } = api({});
    const result = await createConnectorHandler(client, { ...input, authType: "bearer" });
    expect(result.isError).toBe(true);
    expect(sent).toEqual([]);
  });
});

describe("list_connectors", () => {
  it("derives needsSignIn from the Connector's sign-in state", async () => {
    const entry = { kind: "rest_api", baseUrl: "https://a.test", pending: false, config: {} };
    const { api: client } = api({
      items: [
        { ...entry, id: "1", name: "a", signIn: { state: "needs_sign_in" } },
        { ...entry, id: "2", name: "b", signIn: { state: "signed_in" } },
        { ...entry, id: "3", name: "c" },
      ],
    });
    const listed = await client.listConnectorInstances();
    expect(listed.map((c) => c.needsSignIn)).toEqual([true, false, false]);
    expect(listed[0]).toEqual({
      id: "1",
      name: "a",
      kind: "rest_api",
      host: "https://a.test",
      pending: false,
      needsSignIn: true,
    });
  });
});
