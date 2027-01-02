import { httpClient } from "../../../services/httpClient";
import type { AccountDeletionProof, AccountDeletionStatus } from "../types/accountDeletion";

export async function getAccountDeletionStatus(): Promise<AccountDeletionStatus> {
  const response = await httpClient.get<AccountDeletionStatus>("/api/account/deletion");
  return response.data;
}

/** `202`: the account is closed and the session cookie removed. */
export async function requestAccountDeletion(proof: AccountDeletionProof): Promise<void> {
  await httpClient.post("/api/account/deletion", proof);
}
