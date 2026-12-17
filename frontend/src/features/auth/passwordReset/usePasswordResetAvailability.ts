// HEL-1716: what the server says about password reset, read once. `loading` until it answers; `unknown` when the check
// itself failed (the pages then behave as available: the POST answers honestly).

import { useEffect, useState } from "react";

import { getPasswordResetAvailability } from "./passwordResetService";

export type ResetAvailability = "loading" | "available" | "unavailable" | "unknown";

export const RESET_UNAVAILABLE_MESSAGE = "Password reset is unavailable on this server.";

export function usePasswordResetAvailability(): ResetAvailability {
  const [state, setState] = useState<ResetAvailability>("loading");
  useEffect(() => {
    let live = true;
    void getPasswordResetAvailability().then((available) => {
      if (live) setState(available === null ? "unknown" : available ? "available" : "unavailable");
    });
    return () => {
      live = false;
    };
  }, []);
  return state;
}
