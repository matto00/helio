import { isAxiosError } from "axios";

import { httpClient } from "../../../services/httpClient";
import type { AuthoringConversationView } from "../types/authoring";

/** `GET /api/authoring/conversations/:id` (HEL-397 design.md D7) — rehydrates
 *  a conversation's visible thread after a reload. A plain `httpClient` GET
 *  (unlike the SSE POST above, this is a simple JSON round-trip, no streaming
 *  needed) — resolves `null` on a `404` (missing/not-owned, RLS-scoped) so
 *  the caller can degrade to a fresh conversation rather than surfacing an
 *  error for what is an expected, recoverable case (design.md D7). */
export async function fetchAuthoringConversation(
  conversationId: string,
): Promise<AuthoringConversationView | null> {
  try {
    const response = await httpClient.get<AuthoringConversationView>(
      `/api/authoring/conversations/${conversationId}`,
    );
    return response.data;
  } catch (err) {
    if (isAxiosError(err) && err.response?.status === 404) {
      return null;
    }
    throw err;
  }
}

export type { AuthoringConversationView };
