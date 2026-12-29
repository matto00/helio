// HEL-824: types for the Connectors CRUD UI. Mirrors the backend wire shape
// (`ConnectorMeta`/`CreateConnectorRequest`/`UpdateConnectorRequest`/
// `RotateConnectorCredentialRequest`, `backend/src/main/scala/com/helio/api/
// protocols/sources/ConnectorEntityProtocol.scala`) field-for-field.

/** Auth-type vocabulary mirrored from `RestApiAuth`'s existing union
 *  (`frontend/src/features/sources/ui/forms/RestApiForm.tsx`) — REST is the
 *  first and only kind at launch, but this type intentionally lives under
 *  `features/connectors/`, not re-exported from `features/sources/`, so a
 *  future SQL/S3/GCS/BigQuery/Sheets connector kind doesn't have to retrofit
 *  this module's shape. */
export type ConnectorAuthType =
  | "none"
  | "bearer"
  | "api_key"
  | "oauth2"
  | "oauth2_client_credentials"
  | "oauth2_authorization_code";

export type ApiKeyPlacement = "header" | "query";

/** HEL-2275: the sign-in settings of an `oauth2_authorization_code` connector. The client secret is never among them. */
export interface AuthorizationCodeSettings extends ClientCredentialsSettings {
  authorizationUrl: string;
}

/** HEL-2275: whether such a connector can be read, as the server says. */
export interface ConnectorSignIn {
  state: "signed_in" | "needs_sign_in";
  reason?: "not_signed_in" | "ended" | "refused";
  signedInAt?: string;
}

/** HEL-595: how the client signs in at the token URL. */
export type ClientAuthMethod = "basic" | "body";

/** HEL-595: the sign-in settings of an `oauth2_client_credentials` connector. The client secret is never among them. */
export interface ClientCredentialsSettings {
  tokenUrl: string;
  clientId: string;
  scope?: string;
  clientAuth: ClientAuthMethod;
}

export interface ConnectorConfig {
  authType: ConnectorAuthType;
  /** Header or query-param name the api_key credential is attached under. */
  apiKeyName?: string;
  apiKeyPlacement?: ApiKeyPlacement;
  /** HEL-504: the token provider of an `oauth2` connector (`google_sheets`); such a connector holds no credential of its own. */
  oauthProvider?: string;
  /** HEL-595: present for `oauth2_client_credentials`. */
  clientCredentials?: ClientCredentialsSettings;
  /** HEL-2275: present for `oauth2_authorization_code`. */
  authorizationCode?: AuthorizationCodeSettings;
  /** HEL-514: the non-generic brand the connector was created from; absent on generic and pre-brand connectors. */
  brand?: string;
  /** HEL-1717: extra, non-secret request headers sent on every request to the host (validated server-side). */
  defaultHeaders?: Record<string, string>;
  /** Server-owned (HEL-822 design.md Decision 1a revised) — a synthesized
   *  Connector from the legacy bare-`url` dual-support create path. Never
   *  client-settable; present here only to read and badge it. */
  implicit?: boolean;
  [key: string]: unknown;
}

/** A saved, reusable, owner-scoped credentialed host — the wire shape for
 *  `ConnectorMeta`. Structurally incapable of carrying the credential value
 *  itself, same as its backend counterpart. */
export interface Connector {
  id: string;
  ownerId: string;
  name: string;
  kind: string;
  baseUrl: string;
  config: ConnectorConfig;
  createdAt: string;
  updatedAt: string;
  /** HEL-824 design.md Decision 1b — always present, computed server-side. */
  dependentCount: number;
  /** HEL-955 design.md D1/D10: structural pendingness (no credential bound yet) plus the
   *  owner-visible completion signal, once completed through the out-of-band handoff. */
  pending: boolean;
  // spray-json omits an Option=None field entirely rather than writing `null` — both are
  // absent-or-present here, never a literal `null` on the wire.
  completedAt?: string;
  completedBy?: string;
  /** HEL-2275: present for `oauth2_authorization_code` only. */
  signIn?: ConnectorSignIn;
}

export interface CreateConnectorRequest {
  name: string;
  kind: string;
  baseUrl: string;
  config?: ConnectorConfig;
  credential: string;
}

export interface UpdateConnectorRequest {
  name?: string;
  baseUrl?: string;
  config?: ConnectorConfig;
}

export interface RotateConnectorCredentialRequest {
  credential: string;
  /** HEL-2274: moves the Connector in the same request as the credential for its new address. */
  baseUrl?: string;
  /** HEL-2274: the stored address the person saw; nothing is written when it is no longer the stored one. */
  expectedBaseUrl?: string;
  /** HEL-595: only for `oauth2_client_credentials`: new sign-in settings, applied together with the secret. */
  clientCredentials?: ClientCredentialsSettings;
  /** HEL-595: the stored token URL the person saw, as `expectedBaseUrl` is for the base URL. */
  expectedTokenUrl?: string;
  /** HEL-2275: the same as `clientCredentials` for `oauth2_authorization_code`. */
  authorizationCode?: AuthorizationCodeSettings;
}
