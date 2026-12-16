import { psql } from "./db.cjs";

// HEL-1715: a freshly registered user is unverified and would show the verify-your-email banner in every spec that
// only wants an ordinary signed-in user (a row of chrome that moves layout under test). `recordRegisteredUser` marks
// every registered user verified here, unless a spec passes `{ unverified: true }` because the unverified state is what
// it exercises. The e2e backend blanks HELIO_APP_URL, so a user can never be verified through a link there: the column
// is set directly, anchored on the user the backend under test just created.

export function markEmailVerified(userId: string): void {
  psql(`UPDATE users SET email_verified_at = now() WHERE id = '${userId}'::uuid`, {
    label: "HEL-1715 mark verified",
    anchorUserId: userId,
  });
}
