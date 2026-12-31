// HEL-2283/2293: one provider's row in Settings > Connected accounts. It ignores the provider's flag for Disconnect: a user who has a grant
// can always remove it here.

import { useEffect, useRef, useState } from "react";

import { InlineError } from "../../../shared/chrome/InlineError";
import { ConfirmInline } from "../../../shared/ui/ConfirmInline";
import { useFeature } from "../../featureFlags/useFeature";
import type { OAuthGrantStatus } from "../../sources/oauthGrant/useOAuthGrant";
import type { AccountProvider } from "./connectedAccountProviders";
import { SettingsRow } from "./SettingsLayout";
import type { ConnectedAccount } from "./useConnectedAccount";

interface ConnectedAccountRowProps<S extends OAuthGrantStatus> {
  provider: AccountProvider<S>;
  account: ConnectedAccount<S>;
}

export function ConnectedAccountRow<S extends OAuthGrantStatus>({
  provider,
  account,
}: ConnectedAccountRowProps<S>) {
  const { product } = provider;
  const { grant, disconnected } = account;
  const on = useFeature(provider.flag);
  const [confirming, setConfirming] = useState(false);
  const details = grant.details;
  const hint = on && details ? provider.reconnectHint(details) : null;

  const rowRef = useRef<HTMLDivElement>(null);
  const doneRef = useRef<HTMLParagraphElement>(null);
  // Where focus goes once the control that had it is gone.
  const focusNext = useRef<"confirm" | "disconnect" | null>(null);

  useEffect(() => {
    if (disconnected) {
      doneRef.current?.focus();
      return;
    }
    if (focusNext.current === null || grant.busy) return;
    // The first button of the row: Confirm while confirming, Disconnect otherwise.
    rowRef.current?.querySelector("button")?.focus();
    focusNext.current = null;
  }, [confirming, disconnected, grant.busy, grant.status]);

  function confirm() {
    focusNext.current = "disconnect";
    setConfirming(false);
    void grant.disconnect();
  }

  return (
    <SettingsRow label={product}>
      {/* Named, so that two rows' buttons with the same label are told apart. */}
      <div ref={rowRef} className="connected-account" role="group" aria-label={product}>
        {disconnected ? (
          <p ref={doneRef} tabIndex={-1} className="connected-account__text" role="status">
            {product} is disconnected.{grant.notice && ` ${grant.notice}`}
          </p>
        ) : grant.status === "error" ? (
          <>
            <p className="connected-account__text">Could not check your {product} connection.</p>
            <button
              type="button"
              className="connected-account__btn tap-expand-44"
              onClick={() => {
                focusNext.current = "disconnect";
                void grant.refresh();
              }}
            >
              Retry
            </button>
          </>
        ) : (
          <>
            <p className="connected-account__text">{details && provider.statusText(details)}</p>
            <p className="connected-account__note">{provider.effect}</p>
            {!on && (
              <p className="connected-account__note">
                {product} is turned off for your account, so you can&apos;t connect again until it
                is back on.
              </p>
            )}
            {hint && <p className="connected-account__note">{hint}</p>}
            {confirming ? (
              <ConfirmInline
                label={`Disconnect ${product}?`}
                confirmAriaLabel={`Confirm disconnect ${product}`}
                cancelAriaLabel={`Cancel disconnect ${product}`}
                ignoreRepeatClicks
                onConfirm={confirm}
                onCancel={() => {
                  focusNext.current = "disconnect";
                  setConfirming(false);
                }}
              />
            ) : (
              <button
                type="button"
                className="connected-account__btn tap-expand-44"
                disabled={grant.busy}
                onClick={() => {
                  focusNext.current = "confirm";
                  setConfirming(true);
                }}
              >
                Disconnect
              </button>
            )}
            <InlineError error={grant.message} variant="banner" />
          </>
        )}
      </div>
    </SettingsRow>
  );
}
