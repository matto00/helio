import type { UnknownAction } from "@reduxjs/toolkit";

import { awaitWarmClear } from "../../dashboards/tabs/warm/clearWarmHook";
import { getSessionEpoch } from "../../../shared/session/sessionEpoch";

/**
 * HEL-1577 D5a. The per-user client state (kept drafts, recent visits, seen stamps, warm cache) is reset only by
 * `clearAuth`. A session check that gets no answer never dispatches it, so a user could sign in over the previous
 * session's unresolved state. When no `clearAuth` has run since the page loaded (the session epoch is still 0), run
 * one before the sign-in lands.
 *
 * `dispatch` first: the epoch bump at once supersedes a session check still in flight. The caller's own `fulfilled`
 * action then applies the new user (or the MFA challenge), so neither is lost. A failed sign-in never calls this.
 */
export async function discardEarlierSession(
  dispatch: (action: UnknownAction) => unknown,
  clearAuthAction: UnknownAction,
): Promise<void> {
  if (getSessionEpoch() !== 0) return;
  dispatch(clearAuthAction);
  await awaitWarmClear();
}
