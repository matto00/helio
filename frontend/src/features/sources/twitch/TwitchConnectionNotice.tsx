// HEL-2283: what a Twitch source's page says about the grant it reads through, on the shared `GrantConnectionNotice`.

import {
  GrantConnectionNotice,
  type GrantProblem,
  type GrantNoticeProvider,
} from "../oauthGrant/GrantConnectionNotice";
import type { DataSource } from "../types/dataSource";
import { TWITCH_GRANT_API } from "./twitchGrantApi";
import type { TwitchGrantStatus } from "./twitchGrantService";
import { saveTwitchSourcePageRecord } from "./twitchReturnState";

interface TwitchConnectionNoticeProps {
  source: Extract<DataSource, { type: "twitch" }>;
}

/** Null while the grant is usable for a source of `channel`. The account is compared by id: a login can be renamed on Twitch. */
function problemFor(
  grant: TwitchGrantStatus,
  source: TwitchConnectionNoticeProps["source"],
): GrantProblem | null {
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

/** A grant row exists when it is usable or needs a reconnect. */
function stillConnected(grant: TwitchGrantStatus): string | null {
  if (grant.reconnectNeeded) return `Helio still has your Twitch account ${grant.login} on record.`;
  return grant.connected ? `Your Twitch account ${grant.login} is still connected.` : null;
}

export function TwitchConnectionNotice({ source }: TwitchConnectionNoticeProps) {
  const provider: GrantNoticeProvider<TwitchGrantStatus> = {
    api: TWITCH_GRANT_API,
    flag: "twitchSource",
    product: "Twitch",
    problemFor: (grant) => problemFor(grant, source),
    stillConnected,
    saveReturn: saveTwitchSourcePageRecord,
  };
  return <GrantConnectionNotice source={source} provider={provider} />;
}
