// HEL-2275: the address to register with a provider, asked for only while the sign-in type is chosen.

import { useCallback, useEffect, useState } from "react";

import { getRedirectAddress } from "../services/connectorSignInService";

export type RedirectAddress =
  | { status: "loading" }
  | { status: "ready"; address: string }
  | { status: "unavailable" }
  | { status: "error"; retry: () => void };

export function useRedirectAddress(enabled: boolean): RedirectAddress {
  const [answer, setAnswer] = useState<{ address: string | null } | "error" | null>(null);
  const [attempt, setAttempt] = useState(0);
  const retry = useCallback(() => {
    setAnswer(null);
    setAttempt((n) => n + 1);
  }, []);

  useEffect(() => {
    if (!enabled) return undefined;
    let cancelled = false;
    getRedirectAddress().then(
      (address) => {
        if (!cancelled) setAnswer({ address });
      },
      () => {
        if (!cancelled) setAnswer("error");
      },
    );
    return () => {
      cancelled = true;
    };
  }, [enabled, attempt]);

  if (answer === null) return { status: "loading" };
  if (answer === "error") return { status: "error", retry };
  return answer.address === null
    ? { status: "unavailable" }
    : { status: "ready", address: answer.address };
}
