import type { UnknownAction } from "@reduxjs/toolkit";

import { awaitWarmClear } from "../../dashboards/tabs/warm/clearWarmHook";
import { clearAuth, noteAccountDeleted } from "./authSlice";

/** HEL-562: the client half of a deleted account. The server has already removed the session, so this clears what a
 *  sign-out clears (`clearAuth` runs the session resets and drops the signed-in hint) without the logout request.
 *  The notice is noted first, so the sign-in page has it on its first render. */
export async function signOutDeletedAccount(
  dispatch: (action: UnknownAction) => unknown,
): Promise<void> {
  await awaitWarmClear();
  dispatch(noteAccountDeleted());
  dispatch(clearAuth());
}
