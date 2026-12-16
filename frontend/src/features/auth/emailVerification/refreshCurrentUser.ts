// HEL-1715: re-reads `GET /api/auth/me` into the signed-in user (the verification state changes server-side: a link was
// sent, or the address was verified in another tab). Its own file so `authSlice.ts` stays untouched; it only dispatches the
// slice's `setAuth`. A failure keeps the user we have, and a 401 is handled by the global interceptor, so nothing here ever
// signs anyone out.
//
// HEL-1577: the answer belongs to the session that asked. The session epoch is captured when the refresh starts and an
// answer that lands after a sign-out or another sign-in (the epoch moved) is dropped, the rule `rehydrateAuth` applies.

import { createAsyncThunk } from "@reduxjs/toolkit";

import { dispatchIfSameSession, getSessionEpoch } from "../../../shared/session/sessionEpoch";
import { getMeRequest } from "../services/authService";
import { setAuth } from "../state/authSlice";

export const refreshCurrentUser = createAsyncThunk<void, void>(
  "auth/refreshCurrentUser",
  async (_, { dispatch }) => {
    const startEpoch = getSessionEpoch();
    try {
      const user = await getMeRequest();
      dispatchIfSameSession(dispatch, startEpoch, setAuth({ user }));
    } catch {
      // Keep the user already held.
    }
  },
);
