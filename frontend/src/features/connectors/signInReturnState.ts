// What the edit form keeps across the round trip to a connector's provider: a name typed but not saved. The record itself (ownership,
// age, sign-out, consumed once) is `sources/oauthGrant/returnRecord.ts`.

import { isRecord, returnRecordFor } from "../sources/oauthGrant/returnRecord";

export interface KeptName {
  connectorId: string;
  name: string;
}

const RETURN_KEY = "helio.connectorSignIn.return";

function parseValues(value: unknown): KeptName | null {
  if (!isRecord(value)) return null;
  const { connectorId, name } = value;
  if (typeof connectorId !== "string" || typeof name !== "string") return null;
  return { connectorId, name };
}

const record = returnRecordFor(RETURN_KEY, "connectorSignInReturn", parseValues);

/** Called as the browser leaves; with no unsaved name an older record is removed. */
export function keepName(userId: string, connectorId: string, name: string | null): void {
  if (name === null) record.take(userId);
  else record.saveValues(userId, "/connectors", "rest_api", { connectorId, name });
}

/** Read on the landing back from the provider, once. */
export function takeKeptName(userId: string): KeptName | null {
  const saved = record.take(userId);
  return saved?.kind === "values" ? saved.values : null;
}
