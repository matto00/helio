// HEL-562: what the delete-account dialog knows. Local to the dialog on purpose: it is unmounted on close, so nothing
// typed or answered outlives it.

import { isAxiosError } from "axios";
import { useCallback, useEffect, useState } from "react";

import { useAppDispatch } from "../../../hooks/reduxHooks";
import { signOutDeletedAccount } from "../../auth/state/signOutDeletedAccount";
import {
  getAccountDeletionStatus,
  requestAccountDeletion,
} from "../services/accountDeletionService";
import type { AccountDeletionProof, AccountDeletionStatus } from "../types/accountDeletion";

export const LAST_OWNER_MESSAGE = "This is the only owner account, so it cannot be deleted.";
export const FAILED_MESSAGE = "Your account was not deleted. Try again.";
export const UNCONFIRMED_MESSAGE = "We could not confirm that your account was deleted. Try again.";

type Failure =
  | { kind: "proof" }
  | { kind: "recentSignIn" }
  | { kind: "lastOwner" }
  | { kind: "locked"; message: string }
  | { kind: "failed" }
  | { kind: "unconfirmed" };

function failureOf(error: unknown): Failure {
  // No answer from Helio: the account may be closed, so nothing is claimed. 502 and 504 are the hosting's words for a
  // server that did not answer; Helio itself never writes them on this route.
  if (!isAxiosError(error) || error.response === undefined) return { kind: "unconfirmed" };
  if (error.response.status === 502 || error.response.status === 504) {
    return { kind: "unconfirmed" };
  }
  const data = error.response.data as { code?: unknown; message?: unknown } | undefined;
  if (data?.code === "CONFIRMATION_FAILED") return { kind: "proof" };
  if (data?.code === "RECENT_SIGN_IN_REQUIRED") return { kind: "recentSignIn" };
  if (data?.code === "LAST_OWNER") return { kind: "lastOwner" };
  // The lockout's message states the wait (`Retry-After`), so it is shown as the server wrote it.
  if (error.response.status === 429 && typeof data?.message === "string") {
    return { kind: "locked", message: data.message };
  }
  return { kind: "failed" };
}

/** Only the fields the dialog shows are named in a wrong-proof message. */
function messageFor(failure: Failure | null, status: AccountDeletionStatus): string | null {
  switch (failure?.kind) {
    case undefined:
      return null;
    case "proof":
      if (status.passwordRequired && status.codeRequired) {
        return "That password or code is not right.";
      }
      return status.codeRequired ? "That code is not right." : "That password is not right.";
    case "lastOwner":
      return status.blocked ? null : LAST_OWNER_MESSAGE;
    case "locked":
      return failure.message;
    // The dialog turns to the Google sign-in, which says what to do.
    case "recentSignIn":
      return status.recentSignInRequired && !status.recentSignIn ? null : FAILED_MESSAGE;
    case "failed":
      return FAILED_MESSAGE;
    case "unconfirmed":
      return UNCONFIRMED_MESSAGE;
  }
}

export function useAccountDeletion() {
  const dispatch = useAppDispatch();
  const [status, setStatus] = useState<AccountDeletionStatus | null>(null);
  const [unreadable, setUnreadable] = useState(false);
  const [failure, setFailure] = useState<Failure | null>(null);
  const [deleting, setDeleting] = useState(false);

  const read = useCallback(
    () =>
      getAccountDeletionStatus().then(
        (next) => {
          setStatus(next);
          setUnreadable(false);
        },
        () => setUnreadable(true),
      ),
    [],
  );

  useEffect(() => {
    void read();
  }, [read]);

  const submit = useCallback(
    async (proof: AccountDeletionProof) => {
      setDeleting(true);
      setFailure(null);
      try {
        await requestAccountDeletion(proof);
      } catch (error) {
        // What the confirmation needs may have changed (a second factor, the recent sign-in, the last owner).
        await read();
        setFailure(failureOf(error));
        setDeleting(false);
        return;
      }
      await signOutDeletedAccount(dispatch);
    },
    [dispatch, read],
  );

  return {
    status,
    unreadable: unreadable && status === null,
    retry: read,
    error: status === null ? null : messageFor(failure, status),
    proofRefused: failure?.kind === "proof",
    deleting,
    submit,
  };
}
