// HEL-2275: the form state of an OAuth 2.0 sign-in connector and the config block built from it. The server is the authority on what is
// accepted; its 400 is shown as is. The client secret is never part of this block.

import {
  buildClientCredentials,
  clientCredentialsFieldsOf,
  emptyClientCredentialsFields,
  isClientCredentialsComplete,
  type ClientCredentialsFields,
} from "./clientCredentials";
import type { AuthorizationCodeSettings, Connector } from "./types/connector";

export const AUTHORIZATION_CODE = "oauth2_authorization_code" as const;

/** Said on a server that answers `503 SIGN_IN_UNAVAILABLE`. */
export const SIGN_IN_NOT_SET_UP =
  "Signing in to a provider is not set up on this server. The server needs HELIO_API_URL and HELIO_APP_URL.";

export interface AuthorizationCodeFields extends ClientCredentialsFields {
  authorizationUrl: string;
}

export function emptyAuthorizationCodeFields(): AuthorizationCodeFields {
  return { authorizationUrl: "", ...emptyClientCredentialsFields() };
}

export function authorizationCodeFieldsOf(connector: Connector): AuthorizationCodeFields {
  const stored = connector.config.authorizationCode;
  return {
    authorizationUrl: stored?.authorizationUrl ?? "",
    ...clientCredentialsFieldsOf({
      ...connector,
      config: { ...connector.config, clientCredentials: stored },
    }),
  };
}

export function isAuthorizationCodeComplete(fields: AuthorizationCodeFields): boolean {
  return fields.authorizationUrl.trim() !== "" && isClientCredentialsComplete(fields);
}

export function buildAuthorizationCode(fields: AuthorizationCodeFields): AuthorizationCodeSettings {
  return {
    authorizationUrl: fields.authorizationUrl.trim(),
    ...buildClientCredentials(fields),
  };
}
