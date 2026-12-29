// HEL-955 design.md D8: an UNAUTHENTICATED service call for the completion page's submission --
// deliberately NOT a re-use of `connectorEntityService.ts`'s authenticated thunks (which assume
// a logged-in session and would 401 for the out-of-band human this page exists for). Uses the
// shared `httpClient` directly, same as `connectorEntityService.ts`, just without any auth
// assumption baked in -- the backend routes authorize by the completion token alone (`ApiRoutes`
// mounts them behind `completionIdentity`, HEL-1923: a stale session cookie counts as no session, so it never
// 401s into the global interceptor's /login redirect).

import { httpClient } from "../../../services/httpClient";

export interface CompletionRequest {
  token: string;
  credential: string;
}

/** `POST /api/connectors/completion` -- submits a completion token + credential. Every failure
 *  mode (unknown/expired/consumed/superseded token, wrong owner, encryption failure) surfaces as
 *  the SAME generic HTTP error from the backend (design.md D5) -- this call does not attempt to
 *  interpret or distinguish it. */
export async function completeConnector(request: CompletionRequest): Promise<void> {
  await httpClient.post("/api/connectors/completion", request);
}

export interface PendingConnectorAuthShape {
  authType: string;
  apiKeyName?: string;
  apiKeyPlacement?: string;
  /** HEL-2274: the origin the credential will be sent to (HEL-595: the token URL's for `oauth2_client_credentials`); absent when the
   *  stored address does not parse. */
  destination?: string;
  /** HEL-595: for `oauth2_client_credentials`, as whom the typed secret will be sent. */
  clientId?: string;
  /** HEL-595: for `oauth2_client_credentials`, the base URL's origin: where the access token got with the secret goes. */
  apiDestination?: string;
  /** HEL-2275: for `oauth2_authorization_code`, the authorization URL's origin: where the person signs in. */
  authorizationDestination?: string;
  /** HEL-2275: for `oauth2_authorization_code`, the address to register with the provider. */
  redirectAddress?: string;
}

/** `POST /api/connectors/completion/lookup` with `{token}` in the body -- HEL-955 evaluation-1.md CR4: the pending
 *  Connector's INTENDED auth shape (design.md D9: "the completion page renders from it"), so the page never asks the
 *  human to pick an auth type it then discards. HEL-1010: the token is in the body, never the query string, so it
 *  cannot land in an access log (D5). Same byte-identical refusal as the submit for every invalid-token case. */
export async function getPendingConnectorAuthShape(
  token: string,
): Promise<PendingConnectorAuthShape> {
  const response = await httpClient.post<PendingConnectorAuthShape>(
    "/api/connectors/completion/lookup",
    { token },
  );
  return response.data;
}
