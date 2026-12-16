import { configureStore } from "@reduxjs/toolkit";
import { AxiosError, type AxiosResponse } from "axios";

import type { AuthResponse, MfaRequiredResponse, User } from "../types/user";
import { authReducer } from "../state/authSlice";

export const testUser: User = {
  id: "user-1",
  email: "test@example.com",
  displayName: "Test User",
  avatarUrl: null,
  createdAt: "2026-01-01T00:00:00Z",
  tier: "free",
};

// HEL-287 CodeQL #8: AuthResponse no longer carries a token — the session
// identity is delivered via an HttpOnly `Set-Cookie` header, not this body.
export const testAuthResponse: AuthResponse = {
  expiresAt: "2026-12-31T00:00:00Z",
  user: testUser,
};

// HEL-702: returned by `login`/`handleOAuthCallback` in place of
// `testAuthResponse` when the account has MFA enabled.
export const testMfaRequiredResponse: MfaRequiredResponse = {
  mfaRequired: true,
  challengeToken: "challenge-token-123",
};

/** HEL-1577: what the server answers a signed-out `GET /api/auth/me` with. Only a real 401 means "signed out" now, so a
 *  fixture that stands for a signed-out visitor rejects with this, not with a plain `Error`. */
export function unauthorizedError(): AxiosError {
  const response = {
    status: 401,
    headers: {},
    data: {},
    statusText: "",
    config: {},
  } as AxiosResponse;
  return new AxiosError(
    "Request failed with status code 401",
    "ERR_BAD_REQUEST",
    undefined,
    undefined,
    response,
  );
}

export function makeStore() {
  return configureStore({ reducer: { auth: authReducer } });
}
