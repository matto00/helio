/**
 * `create_connector`'s validate-then-call handler + `create_rest_data_source`'s `fetchError`
 * augmentation (HEL-886 design.md Decisions 2/4b). Split into its own small module, mirroring
 * `assertSchemas.ts`'s precedent — `write.ts`'s full ~20-tool Zod-schema surface was
 * pathologically expensive to type-check under Jest at one time (it no longer is),
 * so a unit test imports just this narrow surface instead.
 */

import type { CallToolResult } from "@modelcontextprotocol/sdk/types.js";
import type { HelioApi } from "../helioApi.js";
import type { AuthorizationCodeInput, ClientCredentialsInput } from "../types.js";
import { HelioApiError } from "../httpClient.js";

function jsonResult(value: unknown): CallToolResult {
  return { content: [{ type: "text", text: JSON.stringify(value, null, 2) }] };
}

async function guarded(produce: () => Promise<unknown>): Promise<CallToolResult> {
  try {
    return jsonResult(await produce());
  } catch (err) {
    const message =
      err instanceof HelioApiError
        ? `${err.name} (status ${err.status}) for ${err.url}: ${err.message}`
        : `${(err as Error)?.name ?? "Error"}: ${(err as Error)?.message ?? String(err)}`;
    return { content: [{ type: "text", text: message }], isError: true };
  }
}

/** `create_connector`'s full validate-then-call logic (design.md Decisions 2/4b(i), extended by
 *  HEL-955 design.md D1/D7/D9). `authType: "none"` (or omitted) keeps the original HEL-886
 *  no-credential path unchanged byte-for-byte. Any OTHER `authType` no longer refuses outright
 *  -- it now creates (or re-mints onto, D9) a PENDING Connector and returns its completion URL,
 *  never a credential value: the `api.createPendingConnector` call carries only the intended
 *  auth SHAPE, never a secret, so "no secret passes through a model context" remains a
 *  structural property of this handler. */
export async function createConnectorHandler(
  api: HelioApi,
  input: {
    name: string;
    baseUrl: string;
    kind?: string;
    authType?: string;
    apiKeyName?: string;
    apiKeyPlacement?: string;
    clientCredentials?: ClientCredentialsInput;
    authorizationCode?: AuthorizationCodeInput;
  },
): Promise<CallToolResult> {
  // HEL-2275: the same for a sign-in block.
  if (input.authorizationCode && input.authType !== "oauth2_authorization_code") {
    return {
      content: [
        { type: "text", text: "authorizationCode requires authType 'oauth2_authorization_code'." },
      ],
      isError: true,
    };
  }
  // HEL-595: the no-credential path would drop the block silently, so it is refused before any call.
  if (input.clientCredentials && input.authType !== "oauth2_client_credentials") {
    return {
      content: [
        { type: "text", text: "clientCredentials requires authType 'oauth2_client_credentials'." },
      ],
      isError: true,
    };
  }
  if (input.authType === undefined || input.authType === "none") {
    return guarded(async () => {
      const connector = await api.createConnector({
        name: input.name,
        kind: input.kind ?? "rest_api",
        baseUrl: input.baseUrl,
      });
      return {
        ...connector,
        note:
          "This Connector was created with no credential (authType: none). If the host " +
          "actually requires authentication, requests against it will fail with 401/403 — " +
          "a human must create a credentialed Connector at the in-app /connectors page instead.",
      };
    });
  }
  return guarded(async () => {
    const pending = await api.createPendingConnector({
      name: input.name,
      kind: input.kind ?? "rest_api",
      baseUrl: input.baseUrl,
      authType: input.authType as string,
      apiKeyName: input.apiKeyName,
      apiKeyPlacement: input.apiKeyPlacement,
      clientCredentials: input.clientCredentials,
      authorizationCode: input.authorizationCode,
    });
    const signInNote =
      input.authType === "oauth2_authorization_code"
        ? " After the client secret is submitted, the Connector's owner still has to sign in at the " +
          "provider, on the Connectors page in Helio; no tool can do that for them."
        : "";
    return {
      ...pending,
      note:
        `This Connector is PENDING -- it has no credential yet. Send the completion URL ` +
        `"${pending.completionUrl}" (opened at your Helio app's own URL) to a human, who must ` +
        `submit the real credential there before this Connector (or any REST source referencing ` +
        `it) can be used. The URL expires at ${pending.expiresAt}; re-run create_connector with ` +
        "the same name/baseUrl/authType afterwards to mint a fresh one." +
        signInNote,
    };
  });
}

/** HEL-886 design.md Decision 4b(ii): best-effort augmentation of `create_rest_data_source`'s
 *  `fetchError` -- a 401/403 fetchError means the underlying Connector needs a credential a
 *  human must supply, so this appends the `/connectors` out-of-band pointer. Deliberately
 *  best-effort string matching over a message the backend forwards unmodified
 *  (`ConnectorDriver.scala`), NOT the load-bearing signpost -- that is `createConnectorHandler`'s
 *  constant `note` above, which does not depend on this. Every other `fetchError` (including
 *  `null`) passes through byte-identical. */
export function augmentFetchErrorWithConnectorsHint(fetchError: string | null): string | null {
  if (fetchError === null) return null;
  if (!/\b(401|403)\b/.test(fetchError)) return fetchError;
  return (
    fetchError +
    " This host appears to require authentication — a human must supply the secret: call " +
    "create_connector with that authType for a completion URL, or create the Connector at the " +
    "in-app /connectors page."
  );
}
