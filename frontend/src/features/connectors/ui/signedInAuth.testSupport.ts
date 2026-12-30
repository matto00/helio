/** The `auth` slice of a signed-in user, for specs whose page reads who that is. */
export const signedInAuth = (userId = "u1") => ({
  currentUser: {
    id: userId,
    email: `${userId}@example.invalid`,
    displayName: null,
    avatarUrl: null,
    createdAt: "2026-01-01T00:00:00Z",
    tier: "free" as const,
    features: {},
  },
  status: "authenticated" as const,
  submitStatus: "idle" as const,
  mfaChallenge: null,
});
