// HEL-595: the form state of an OAuth 2.0 client-credentials connector and the config block built from it. The server is the authority on
// what is accepted; its 400 is shown as is. The client secret is never part of this block.

import type { ClientAuthMethod, ClientCredentialsSettings, Connector } from "./types/connector";

export const CLIENT_CREDENTIALS = "oauth2_client_credentials" as const;

export interface ClientCredentialsFields {
  tokenUrl: string;
  clientId: string;
  scope: string;
  clientAuth: ClientAuthMethod;
}

export function emptyClientCredentialsFields(): ClientCredentialsFields {
  return { tokenUrl: "", clientId: "", scope: "", clientAuth: "basic" };
}

export function clientCredentialsFieldsOf(connector: Connector): ClientCredentialsFields {
  const stored = connector.config.clientCredentials;
  return {
    tokenUrl: stored?.tokenUrl ?? "",
    clientId: stored?.clientId ?? "",
    scope: stored?.scope ?? "",
    clientAuth: stored?.clientAuth ?? "basic",
  };
}

export function isClientCredentialsComplete(fields: ClientCredentialsFields): boolean {
  return fields.tokenUrl.trim() !== "" && fields.clientId.trim() !== "";
}

export function buildClientCredentials(fields: ClientCredentialsFields): ClientCredentialsSettings {
  const scope = fields.scope.trim();
  return {
    tokenUrl: fields.tokenUrl.trim(),
    clientId: fields.clientId.trim(),
    ...(scope === "" ? {} : { scope }),
    clientAuth: fields.clientAuth,
  };
}
