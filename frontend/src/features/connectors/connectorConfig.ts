// HEL-595: the one place the create modal and the in-chat setup build a new connector's `config` and decide what it takes as a credential.

import {
  AUTHORIZATION_CODE,
  buildAuthorizationCode,
  isAuthorizationCodeComplete,
} from "./authorizationCode";
import { isGenericBrand } from "./brandOfConnector";
import {
  buildClientCredentials,
  CLIENT_CREDENTIALS,
  isClientCredentialsComplete,
} from "./clientCredentials";
import type { ConnectorBrand } from "./connectorBrands";
import type { ConnectorConfig } from "./types/connector";
import type { ConnectorCredentialFieldValue } from "./ui/ConnectorCredentialField";

export function buildConnectorConfig(
  brand: ConnectorBrand,
  value: ConnectorCredentialFieldValue,
  defaultHeaders: Record<string, string> = {},
): ConnectorConfig {
  const oauthProvider = brand.oauthProvider;
  return {
    authType: value.authType,
    ...(oauthProvider ? { oauthProvider } : {}),
    ...(isGenericBrand(brand) ? {} : { brand: brand.id }),
    ...(value.authType === "api_key"
      ? { apiKeyName: value.apiKeyName, apiKeyPlacement: value.apiKeyPlacement }
      : {}),
    ...(value.authType === CLIENT_CREDENTIALS
      ? { clientCredentials: buildClientCredentials(value.clientCredentials) }
      : {}),
    ...(value.authType === AUTHORIZATION_CODE
      ? { authorizationCode: buildAuthorizationCode(value.authorizationCode) }
      : {}),
    ...(Object.keys(defaultHeaders).length > 0 ? { defaultHeaders } : {}),
  };
}

/** True when the auth type takes no secret: no auth, or the user's own grant. */
function takesNoSecret(value: ConnectorCredentialFieldValue): boolean {
  return value.authType === "none" || value.authType === "oauth2";
}

/** The `credential` of a create request (HEL-822: no auth sends an explicitly empty one). */
export function credentialOf(value: ConnectorCredentialFieldValue): string {
  return takesNoSecret(value) ? "" : value.credential;
}

/** The message to show instead of submitting, or `null` when the credential part is complete. */
export function credentialProblem(value: ConnectorCredentialFieldValue): string | null {
  if (value.authType === AUTHORIZATION_CODE) {
    return isAuthorizationCodeComplete(value.authorizationCode) && value.credential.trim() !== ""
      ? null
      : "An authorization URL, token URL, client ID and client secret are required.";
  }
  if (value.authType === CLIENT_CREDENTIALS) {
    return isClientCredentialsComplete(value.clientCredentials) && value.credential.trim() !== ""
      ? null
      : "A token URL, client ID and client secret are required.";
  }
  if (takesNoSecret(value) || value.credential.trim() !== "") return null;
  return "A credential is required for this authentication type.";
}
