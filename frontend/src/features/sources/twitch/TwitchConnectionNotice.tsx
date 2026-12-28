// HEL-2283: what a Twitch source's page says about the grant it reads through, and the Reconnect or Connect that starts from here. Only the
// source's owner sees this page. There is no Disconnect here: it is in Settings.

import { useEffect, useRef } from "react";
import { Link } from "react-router-dom";

import "./TwitchConnectionNotice.css";
import { useAppSelector } from "../../../hooks/reduxHooks";
import { InlineError } from "../../../shared/chrome/InlineError";
import { useFeature } from "../../featureFlags/useFeature";
import { onSourceReadFailed } from "../hooks/sourceReadFailures";
import { useOAuthGrant, type OAuthGrant } from "../oauthGrant/useOAuthGrant";
import type { DataSource } from "../types/dataSource";
import { TWITCH_GRANT_API } from "./twitchGrantApi";
import type { TwitchGrantStatus } from "./twitchGrantService";
import { saveTwitchSourcePageRecord } from "./twitchReturnState";

interface TwitchConnectionNoticeProps {
  source: Extract<DataSource, { type: "twitch" }>;
}

interface Problem {
  text: string;
  action: "Connect Twitch" | "Reconnect Twitch";
}

/** Null while the grant is usable for a source of `channel`. The account is compared by id: a login can be renamed on Twitch. */
function problemFor(
  grant: TwitchGrantStatus,
  source: TwitchConnectionNoticeProps["source"],
): Problem | null {
  const { channel, broadcasterId } = source.config;
  const login = grant.login ?? "another account";
  // An answer without the id (an older backend) never claims a wrong account.
  const otherAccount = grant.broadcasterId !== undefined && grant.broadcasterId !== broadcasterId;
  if (grant.reconnectNeeded) {
    return {
      action: "Reconnect Twitch",
      text: otherAccount
        ? `Twitch access was revoked or expired, so this source can't be read. Reconnect Twitch as ${channel} to read it again.`
        : `Twitch access for ${grant.login ?? channel} was revoked or expired, so this source can't be read. Reconnect Twitch to read it again.`,
    };
  }
  if (!grant.connected) {
    return {
      action: "Connect Twitch",
      text: `Twitch is not connected, so this source can't be read. Connect Twitch as ${channel} to read it again.`,
    };
  }
  if (!otherAccount) return null;
  return {
    action: "Reconnect Twitch",
    text: `This source reads the Twitch channel ${channel}, but ${login} is connected. Reconnect Twitch as ${channel} to read it. Helio keeps one Twitch account, so sources that read ${login} then stop working.`,
  };
}

function OffText({ grant }: { grant: OAuthGrant<TwitchGrantStatus> }) {
  // A grant row exists when it is usable or needs a reconnect; a failed status read says nothing more.
  const row =
    grant.status !== "error" && (grant.details?.connected || grant.details?.reconnectNeeded)
      ? grant.details
      : null;
  return (
    <>
      <p className="twitch-connection__text">
        Twitch is turned off for your account, so this source can&apos;t be read. The source and its
        saved data are kept.
      </p>
      {row && (
        <p className="twitch-connection__text">
          {row.reconnectNeeded
            ? `Helio still has your Twitch account ${row.login} on record.`
            : `Your Twitch account ${row.login} is still connected.`}{" "}
          You can disconnect it in <Link to="/settings#connected-accounts">Settings</Link>.
        </p>
      )}
    </>
  );
}

export function TwitchConnectionNotice({ source }: TwitchConnectionNoticeProps) {
  const twitchOn = useFeature("twitchSource");
  const userId = useAppSelector((state) => state.auth.currentUser?.id ?? null);
  const grant = useOAuthGrant(TWITCH_GRANT_API);
  const { refresh, status, unavailable, busy, message } = grant;
  const ref = useRef<HTMLDivElement>(null);

  useEffect(() => onSourceReadFailed(source.id, () => void refresh()), [source.id, refresh]);

  // Retry and a 503 from Connect remove the button that had focus, which would otherwise fall to the page.
  const pressed = useRef(false);
  useEffect(() => {
    if (!pressed.current || busy) return;
    if (document.activeElement === null || document.activeElement === document.body) {
      pressed.current = false;
      ref.current?.focus();
    }
  }, [status, unavailable, busy]);

  function connect() {
    pressed.current = true;
    void grant.connect(() => {
      // The record names its user; without a signed-in user there is nothing safe to keep.
      if (userId === null) return;
      saveTwitchSourcePageRecord(userId, { id: source.id, name: source.name });
    });
  }

  const problem = grant.details ? problemFor(grant.details, source) : null;

  return (
    <div ref={ref} tabIndex={-1} className="twitch-connection" aria-live="polite">
      {!twitchOn ? (
        <OffText grant={grant} />
      ) : unavailable ? (
        <p className="twitch-connection__text">Twitch is not available yet.</p>
      ) : status === "error" ? (
        <>
          <p className="twitch-connection__text">Could not check your Twitch connection.</p>
          <button
            type="button"
            className="source-detail-panel__preview-btn tap-expand-44"
            onClick={() => {
              pressed.current = true;
              void refresh();
            }}
          >
            Retry
          </button>
        </>
      ) : problem ? (
        <>
          <p className="twitch-connection__text">{problem.text}</p>
          <button
            type="button"
            className="source-detail-panel__preview-btn tap-expand-44"
            disabled={busy}
            onClick={connect}
          >
            {problem.action}
          </button>
        </>
      ) : null}
      <InlineError error={message} variant="banner" />
    </div>
  );
}
