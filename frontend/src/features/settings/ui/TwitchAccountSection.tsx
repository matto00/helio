// HEL-2283: Settings > Connected accounts. It ignores the `twitchSource` flag: a user who has a Twitch grant, usable or not, can always
// disconnect it here. Without a grant there is no section at all.

import { isAxiosError } from "axios";
import { useEffect, useMemo, useRef, useState } from "react";

import { InlineError } from "../../../shared/chrome/InlineError";
import { ConfirmInline } from "../../../shared/ui/ConfirmInline";
import { useFeature } from "../../featureFlags/useFeature";
import { useOAuthGrant } from "../../sources/oauthGrant/useOAuthGrant";
import { TWITCH_DISCONNECT_EFFECT } from "../../sources/twitch/twitchDisconnectText";
import { TWITCH_GRANT_API } from "../../sources/twitch/twitchGrantApi";
import type { TwitchGrantStatus } from "../../sources/twitch/twitchGrantService";
import { SettingsRow, SettingsSection } from "./SettingsLayout";
import { useScrollToHashSection } from "./useScrollToHashSection";
import "./TwitchAccountSection.css";

interface TwitchAccountSectionProps {
  /** The page's own loading flags: the sections above move this one as they settle. */
  settledFlags: readonly boolean[];
}

export function TwitchAccountSection({ settledFlags }: TwitchAccountSectionProps) {
  const twitchOn = useFeature("twitchSource");
  const [disconnected, setDisconnected] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const api = useMemo(
    () => ({
      ...TWITCH_GRANT_API,
      // An older backend answers `403` while the flag is off: there is nothing to show then.
      getStatus: () =>
        TWITCH_GRANT_API.getStatus().catch((err: unknown): TwitchGrantStatus => {
          if (isAxiosError(err) && err.response?.status === 403) {
            return { connected: false, reconnectNeeded: false };
          }
          throw err;
        }),
      // The DELETE's own success is what is said: the status read after it may fail.
      disconnect: () => TWITCH_GRANT_API.disconnect().then(() => setDisconnected(true)),
    }),
    [],
  );
  const grant = useOAuthGrant(api);
  const details = grant.details;
  const hasGrant = details != null && (details.connected || details.reconnectNeeded);
  const shown = disconnected || grant.status === "error" || hasGrant;

  useScrollToHashSection("connected-accounts", [shown, ...settledFlags]);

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

  if (!shown) return null;

  return (
    <SettingsSection
      id="connected-accounts"
      title="Connected accounts"
      headingId="settings-connected-accounts-heading"
      description="Accounts on other services that Helio reads for you."
    >
      <SettingsRow label="Twitch">
        <div ref={rowRef} className="connected-account">
          {disconnected ? (
            <p ref={doneRef} tabIndex={-1} className="connected-account__text" role="status">
              Twitch is disconnected.
            </p>
          ) : grant.status === "error" ? (
            <>
              <p className="connected-account__text">Could not check your Twitch connection.</p>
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
              <p className="connected-account__text">
                {details?.reconnectNeeded
                  ? `Access for ${details.login} was revoked or expired.`
                  : `Connected as ${details?.login}.`}
              </p>
              <p className="connected-account__note">{TWITCH_DISCONNECT_EFFECT}</p>
              {!twitchOn && (
                <p className="connected-account__note">
                  Twitch is turned off for your account, so you can&apos;t connect again until it is
                  back on.
                </p>
              )}
              {twitchOn && details?.reconnectNeeded && (
                <p className="connected-account__note">
                  You can reconnect on the page of a Twitch source, or in Add source.
                </p>
              )}
              {confirming ? (
                <ConfirmInline
                  label="Disconnect Twitch?"
                  confirmAriaLabel="Confirm disconnect Twitch"
                  cancelAriaLabel="Cancel disconnect Twitch"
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
    </SettingsSection>
  );
}
