// Beta access section (HEL-704 tasks.md 6.3) — third Settings section, mounted below Preferences
// and Agent memory. Tier-aware (settings-beta-access-ui spec): a `free`-tier user sees a
// "Request Beta access" action plus a code-entry field with a redeem action; `beta`/`owner`
// instead see a confirmation and no controls. Follows `PreferencesEditor.tsx`'s established
// pattern — shared `TextField`, explicit action buttons, `InlineError` for status.

import { type FormEvent, useState } from "react";

import { InlineError } from "../../../shared/chrome/InlineError";
import { TextField } from "../../../shared/ui/index";
import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import {
  LINK_REQUESTED_MESSAGE,
  useSendVerificationLink,
} from "../../auth/emailVerification/useSendVerificationLink";
import { redeemInviteCodeThunk, requestBetaAccessThunk } from "../state/settingsSlice";
import "./BetaAccessSection.css";
import { SettingsRow } from "./SettingsLayout";

function UnverifiedBetaNotice({ canSend }: { canSend: boolean }) {
  const { status, send } = useSendVerificationLink();
  return (
    <div className="beta-access-section">
      <SettingsRow label="Status">
        <div className="beta-access-section__request">
          <p className="beta-access-section__status">
            Verify your email address to request Beta access or redeem an invite code.
            {canSend ? "" : " This server cannot send email right now."}
          </p>
          {canSend && (
            <button
              type="button"
              className="beta-access-section__request-btn"
              onClick={send}
              disabled={status.phase === "sending"}
            >
              {status.phase === "sending" ? "Sending…" : "Send verification link"}
            </button>
          )}
          {status.phase === "requested" && (
            <p className="beta-access-section__confirmation" role="status">
              {LINK_REQUESTED_MESSAGE}
            </p>
          )}
          {(status.phase === "refused" || status.phase === "error") && (
            <InlineError error={status.message} />
          )}
        </div>
      </SettingsRow>
    </div>
  );
}

export function BetaAccessSection() {
  const dispatch = useAppDispatch();
  const currentUser = useAppSelector((state) => state.auth.currentUser);
  const { requestStatus, requestError, redeemStatus, redeemError } = useAppSelector(
    (state) => state.settings.betaAccess,
  );
  const [code, setCode] = useState("");

  // No identity resolved yet (e.g. rehydration in flight) — nothing meaningful to render.
  if (!currentUser) return null;

  if (currentUser.tier !== "free") {
    return (
      <div className="beta-access-section">
        <SettingsRow label="Status">
          <p className="beta-access-section__confirmation beta-access-section__status">
            {currentUser.tier === "owner" ? "You have Owner access." : "You have Beta access."}
          </p>
        </SettingsRow>
      </div>
    );
  }

  // HEL-1715: the server refuses a request or redemption (403 EMAIL_UNVERIFIED) until the address is verified, so the
  // controls would only fail; say what to do instead. An older backend reports no state: the controls show as before.
  if (currentUser.emailVerification !== undefined && currentUser.emailVerification !== "verified") {
    return <UnverifiedBetaNotice canSend={currentUser.emailVerification !== "unavailable"} />;
  }

  const isRequesting = requestStatus === "loading";
  const isRedeeming = redeemStatus === "loading";

  function handleRequest() {
    void dispatch(requestBetaAccessThunk());
  }

  async function handleRedeem(event: FormEvent) {
    event.preventDefault();
    const trimmed = code.trim();
    if (!trimmed || isRedeeming) return;
    try {
      await dispatch(redeemInviteCodeThunk(trimmed)).unwrap();
      // Only cleared on success — a rejected code leaves the input in place so the user can see
      // what they submitted (settings-beta-access-ui spec: "leave state unchanged").
      setCode("");
    } catch {
      // redeemError (from the slice) already carries the message this component renders below.
    }
  }

  return (
    <div className="beta-access-section">
      <SettingsRow label="Request">
        <div className="beta-access-section__request">
          {requestStatus === "succeeded" ? (
            <p className="beta-access-section__confirmation">
              Request sent — the owner has been notified.
            </p>
          ) : (
            <button
              type="button"
              className="beta-access-section__request-btn"
              onClick={handleRequest}
              disabled={isRequesting}
            >
              {isRequesting ? "Requesting…" : "Request Beta access"}
            </button>
          )}
          <InlineError error={requestError} />
        </div>
      </SettingsRow>

      <SettingsRow label="Invite code">
        <form className="beta-access-section__redeem" onSubmit={handleRedeem}>
          <TextField
            value={code}
            onChange={(e) => setCode(e.target.value)}
            placeholder="Enter invite code"
            aria-label="Invite code"
            disabled={isRedeeming}
          />
          <button
            type="submit"
            className="beta-access-section__redeem-btn"
            disabled={isRedeeming || !code.trim()}
          >
            {isRedeeming ? "Redeeming…" : "Redeem code"}
          </button>
          <InlineError error={redeemError} />
        </form>
      </SettingsRow>
    </div>
  );
}
