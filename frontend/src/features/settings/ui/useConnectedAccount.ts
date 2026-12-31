// HEL-2283/2293: one provider's grant as Settings > Connected accounts sees it, and whether it has a row at all.

import { isAxiosError } from "axios";
import { useMemo, useState } from "react";

import { useOAuthGrant, type OAuthGrantStatus } from "../../sources/oauthGrant/useOAuthGrant";
import type { AccountProvider } from "./connectedAccountProviders";

export function useConnectedAccount<S extends OAuthGrantStatus>(provider: AccountProvider<S>) {
  const [disconnected, setDisconnected] = useState(false);
  const api = useMemo(
    () => ({
      ...provider.api,
      getStatus: () =>
        provider.api.getStatus().catch((err: unknown): S => {
          if (isAxiosError(err) && err.response?.status === 403) return provider.none;
          throw err;
        }),
      // The DELETE's own success is what is said: the status read after it may fail.
      disconnect: () =>
        provider.api.disconnect().then((notice) => {
          setDisconnected(true);
          return notice;
        }),
    }),
    [provider],
  );
  const grant = useOAuthGrant(api);
  const hasGrant = grant.details != null && provider.hasGrant(grant.details);
  return { grant, disconnected, shown: disconnected || grant.status === "error" || hasGrant };
}

export type ConnectedAccount<S extends OAuthGrantStatus> = ReturnType<
  typeof useConnectedAccount<S>
>;
