import { type FormEvent, useCallback, useId, useState } from "react";

import { useAppSelector } from "../../../hooks/reduxHooks";
import { InlineError } from "../../../shared/chrome/InlineError";
import { FormField } from "../../../shared/ui/FormField";
import { TextField } from "../../../shared/ui/index";
import { Modal } from "../../../shared/ui/Modal";
import { Spinner } from "../../../shared/ui/Spinner";
import { GoogleSignInButton, GoogleSignInError } from "../../auth/ui/GoogleSignInButton";
import { useGoogleSignIn } from "../../auth/ui/useGoogleSignIn";
import { DeleteAccountConsequences } from "./DeleteAccountConsequences";
import { LAST_OWNER_MESSAGE, useAccountDeletion } from "./useAccountDeletion";

/** Where the Google round trip brings the person back to. */
export const DELETE_ACCOUNT_PATH = "/settings#delete-account";

/** Mounted only while open, so closing it drops everything typed. */
export function DeleteAccountDialog({ onClose }: { onClose: () => void }) {
  const email = useAppSelector((state) => state.auth.currentUser?.email);
  const { status, unreadable, retry, error, proofRefused, deleting, submit } = useAccountDeletion();
  const google = useGoogleSignIn(DELETE_ACCOUNT_PATH);
  const [password, setPassword] = useState("");
  const [code, setCode] = useState("");
  const id = useId();
  const formId = `${id}-form`;
  const errorId = `${id}-error`;
  // The message is the last thing in a long dialog, so each one is brought into view as it appears.
  const showError = useCallback((node: HTMLDivElement | null) => {
    node?.scrollIntoView?.({ block: "nearest" });
  }, []);

  const blocked = status?.blocked !== undefined;
  const signInAgain = !blocked && status?.recentSignInRequired === true && !status.recentSignIn;
  const confirming = status !== null && !blocked && !signInAgain;
  const askPassword = confirming && status.passwordRequired;
  const askCode = confirming && status.codeRequired;
  const ready = confirming && (!askPassword || password !== "") && (!askCode || code.trim() !== "");

  function handleSubmit(event: FormEvent) {
    event.preventDefault();
    if (!ready || deleting) return;
    void submit({
      ...(askPassword ? { password } : {}),
      ...(askCode ? { code: code.trim() } : {}),
    });
  }

  // A request under way cannot be taken back, so the dialog stays until it is answered.
  function close() {
    if (!deleting) onClose();
  }

  const invalid = proofRefused
    ? ({ "aria-invalid": true, "aria-describedby": errorId } as const)
    : {};

  return (
    <Modal
      open
      onClose={close}
      title="Delete your account?"
      footer={
        <>
          <button
            type="button"
            className="ui-modal-btn ui-modal-btn--secondary"
            onClick={close}
            disabled={deleting}
          >
            Cancel
          </button>
          {confirming && (
            <button
              type="submit"
              form={formId}
              className="ui-modal-btn delete-account__confirm"
              disabled={!ready || deleting}
            >
              {deleting ? "Deleting…" : "Delete my account"}
            </button>
          )}
        </>
      }
    >
      <div className="delete-account">
        {email !== undefined && (
          <p className="delete-account__who">
            Signed in as <strong>{email}</strong>
          </p>
        )}
        <DeleteAccountConsequences />

        {status === null && !unreadable && (
          <div className="delete-account__loading">
            <Spinner size="md" />
            <span className="sr-only">Loading</span>
          </div>
        )}
        {unreadable && (
          <InlineError
            variant="banner"
            error="Couldn't check what is needed to delete your account."
            onRetry={() => void retry()}
          />
        )}

        {blocked && <InlineError variant="banner" kind="forbidden" error={LAST_OWNER_MESSAGE} />}

        {signInAgain && (
          <div className="delete-account__sign-in">
            <p>
              To confirm it is you, sign in with Google again. Then come back here within 10
              minutes.
            </p>
            <GoogleSignInButton google={google} />
            <GoogleSignInError error={google.error} />
          </div>
        )}

        {confirming && (
          <form id={formId} className="delete-account__form" onSubmit={handleSubmit} noValidate>
            {askPassword && (
              <FormField label="Password" htmlFor={`${id}-password`}>
                <TextField
                  id={`${id}-password`}
                  type="password"
                  autoComplete="current-password"
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  {...invalid}
                />
              </FormField>
            )}
            {askCode && (
              <FormField
                label="Code from your authenticator app, or a backup code"
                htmlFor={`${id}-code`}
              >
                <TextField
                  id={`${id}-code`}
                  mono
                  autoComplete="one-time-code"
                  autoCapitalize="none"
                  spellCheck={false}
                  value={code}
                  onChange={(e) => setCode(e.target.value)}
                  {...invalid}
                />
              </FormField>
            )}
          </form>
        )}
        {error !== null && (
          <div id={errorId} ref={showError} className="delete-account__error">
            <InlineError variant="banner" error={error} />
          </div>
        )}
      </div>
    </Modal>
  );
}
