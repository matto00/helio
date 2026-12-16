// HEL-1715: one "send me a verification link" action shared by the banner and Settings. It never claims the email
// arrived: an accepted request says only that one was requested, and an unknown outcome says the email may still come.

import { useCallback, useEffect, useRef, useState } from "react";

import { useAppDispatch } from "../../../hooks/reduxHooks";
import { sendVerificationLink } from "./emailVerificationService";
import { refreshCurrentUser } from "./refreshCurrentUser";

export type SendLinkStatus =
  | { phase: "idle" }
  | { phase: "sending" }
  | { phase: "requested" }
  | { phase: "refused"; message: string }
  | { phase: "error"; message: string };

export const LINK_REQUESTED_MESSAGE = "Link requested. It should arrive shortly; check spam too.";

export function useSendVerificationLink(): { status: SendLinkStatus; send: () => void } {
  const dispatch = useAppDispatch();
  const [status, setStatus] = useState<SendLinkStatus>({ phase: "idle" });
  const mounted = useRef(true);
  const inFlight = useRef(false);

  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  const send = useCallback(() => {
    if (inFlight.current) return;
    inFlight.current = true;
    setStatus({ phase: "sending" });
    void sendVerificationLink()
      .then(async (outcome) => {
        // An accepted, unknown or already-verified answer changes what the server reports about this account.
        if (outcome.kind !== "failed" && outcome.kind !== "rejected") {
          await dispatch(refreshCurrentUser());
        }
        if (!mounted.current) return;
        if (outcome.kind === "accepted") setStatus({ phase: "requested" });
        else if (outcome.kind === "failed") setStatus({ phase: "error", message: outcome.message });
        else setStatus({ phase: "refused", message: outcome.message });
      })
      .finally(() => {
        inFlight.current = false;
      });
  }, [dispatch]);

  return { status, send };
}
