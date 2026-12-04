import { configureStore } from "@reduxjs/toolkit";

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

export function makeStore() {
  return configureStore({ reducer: { auth: authReducer } });
}
