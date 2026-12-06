// HEL-1861: the share viewer sends its dashboard share token in a request header, never as a `?token=` query parameter,
// so the token stays out of every API URL (and out of any log that records URLs). The page URL keeps its `?token=`
// (the share-link format is unchanged). The header name is shared with the backend through
// `shared-test-fixtures/share-token-header/header.json`.

export const SHARE_TOKEN_HEADER = "X-Share-Token";

/** An axios config fragment carrying the share token, or `{}` (no `headers` key at all) when there is none, as for a
 *  signed-in grantee whom the route admits by their grant. Spread it into the request config. */
export function shareTokenHeaders(token: string | undefined): {
  headers?: Record<string, string>;
} {
  return token === undefined ? {} : { headers: { [SHARE_TOKEN_HEADER]: token } };
}
