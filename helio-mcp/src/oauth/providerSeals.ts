/**
 * The OAuth provider's sealed-value shapes, TTL/size limits and small helpers, split from
 * `provider.ts` (HEL-1945). `provider.ts` re-exports the public names, so importers keep `./provider.js`.
 */

import { randomBytes } from "node:crypto";

export const MAX_CLIENT_PROJECTION_BYTES = 2048;
export const MAX_STATE_CHARS = 1024;
export const MAX_CLIENT_NAME_CHARS = 40;

export interface ClientSeal extends Record<string, unknown> {
  redirect_uris: string[];
  client_name?: string;
  grant_types?: string[];
  response_types?: string[];
}

export interface PendingSeal extends Record<string, unknown> {
  clientIdHash: string;
  clientName: string;
  redirectUri: string;
  codeChallenge: string;
  state?: string;
  exp: number;
}

export interface CodeSeal extends Record<string, unknown> {
  pat: string;
  clientIdHash: string;
  redirectUri: string;
  codeChallenge: string;
}

export interface AccessSeal extends Record<string, unknown> {
  pat: string;
  clientIdHash: string;
  exp: number;
}

export interface RefreshSeal extends Record<string, unknown> {
  pat: string;
  clientIdHash: string;
  resource: string;
  familyId: string;
  jti: string;
}

export interface ProviderOptions {
  readonly familyTimeoutMs?: number;
  /** One-line logger; receives status codes and error names only, never token material. */
  readonly log?: (line: string) => void;
}

export const REVOKED_MESSAGE = "authorization was revoked; authorize again";
export const newJti = (): string => randomBytes(32).toString("base64url");

/** Fragment dropped and one trailing slash ignored, as the SDK's bearer check compares. */
export function comparableResource(value: URL | string): string {
  const text = String(value);
  const hash = text.indexOf("#");
  return (hash === -1 ? text : text.slice(0, hash)).replace(/\/$/, "");
}
