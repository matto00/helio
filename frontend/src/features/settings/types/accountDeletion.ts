/** `GET /api/account/deletion` (`schemas/auth/account-deletion-status-response.schema.json`). */
export interface AccountDeletionStatus {
  passwordRequired: boolean;
  codeRequired: boolean;
  recentSignInRequired: boolean;
  recentSignIn: boolean;
  /** Absent unless the account cannot be deleted. */
  blocked?: "last_owner";
}

/** `POST /api/account/deletion` (`schemas/auth/account-deletion-request.schema.json`). */
export interface AccountDeletionProof {
  password?: string;
  code?: string;
}
