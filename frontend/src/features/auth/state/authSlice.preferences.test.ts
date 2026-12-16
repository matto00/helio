// The original file imported the real store at module scope (side effects: listener and session-reset registration), so
// every part keeps that import even where nothing reads it.
import "../../../store/store";

import * as authService from "../services/authService";
import type { AuthResponse, User } from "../types/user";
import {
  applyAppearancePreferences,
  applyShellPreferences,
  handleOAuthCallback,
  login,
  rehydrateAuth,
  saveAppearancePreferences,
  setAuth,
  updateUserPreferences,
} from "./authSlice";
import { makeStore, testAuthResponse, testUser } from "../test/authSliceFixtures";

jest.mock("../services/authService");

const mockedAuthService = jest.mocked(authService);

describe("handleOAuthCallback thunk", () => {
  it("sets authenticated state on successful OAuth callback", async () => {
    const oauthUser: User = {
      id: "google-user-1",
      email: "google@example.com",
      displayName: "Google User",
      avatarUrl: "https://example.com/avatar.jpg",
      createdAt: "2026-01-01T00:00:00Z",
      tier: "free",
    };
    const oauthResponse: AuthResponse = {
      expiresAt: "2026-12-31T00:00:00Z",
      user: oauthUser,
    };
    mockedAuthService.oauthCallbackRequest.mockResolvedValue(oauthResponse);

    const store = makeStore();
    const result = await store.dispatch(handleOAuthCallback({ code: "auth-code-123" }));

    expect(handleOAuthCallback.fulfilled.match(result)).toBe(true);
    expect(store.getState().auth.status).toBe("authenticated");
    expect(store.getState().auth.currentUser).toEqual(oauthUser);
  });

  // HEL-1577 D5b: a failed callback does not decide the session; the check running beside it does.
  it("leaves the session status alone on OAuth callback failure", async () => {
    mockedAuthService.oauthCallbackRequest.mockRejectedValue(new Error("exchange failed"));

    const store = makeStore();
    const result = await store.dispatch(handleOAuthCallback({ code: "bad-code" }));

    expect(handleOAuthCallback.rejected.match(result)).toBe(true);
    expect(result.payload).toBe("OAuth sign-in failed.");
    expect(store.getState().auth.status).toBe("idle");
    expect(store.getState().auth.currentUser).toBeNull();
  });

  it("passes state param to oauthCallbackRequest when provided", async () => {
    mockedAuthService.oauthCallbackRequest.mockResolvedValue(testAuthResponse);

    const store = makeStore();
    await store.dispatch(handleOAuthCallback({ code: "code-abc", state: "csrf-state-xyz" }));

    expect(mockedAuthService.oauthCallbackRequest).toHaveBeenCalledWith(
      "code-abc",
      "csrf-state-xyz",
    );
  });
});

describe("updateUserPreferences thunk", () => {
  it("updates currentUser.preferences on successful update", async () => {
    const preferences = { accentColor: "#3b82f6", zoomLevels: { "dash-1": 1.5 } };
    mockedAuthService.updateUserPreferencesRequest.mockResolvedValue(preferences);

    mockedAuthService.loginRequest.mockResolvedValue(testAuthResponse);
    const store = makeStore();
    await store.dispatch(login({ email: "test@example.com", password: "pass1234" }));

    await store.dispatch(
      updateUserPreferences({
        fields: ["accentColor"],
        user: { accentColor: "#3b82f6" },
      }),
    );

    const state = store.getState().auth;
    expect(state.currentUser?.preferences).toEqual(preferences);
  });
});

describe("rehydrateAuth with preferences", () => {
  beforeEach(() => {
    document.documentElement.style.removeProperty("--app-accent");
  });

  it("stores the user's accentColor preference in state without applying it to the DOM directly", async () => {
    const userWithPrefs: User = {
      ...testUser,
      preferences: {
        accentColor: "#f97316",
        zoomLevels: {},
      },
    };

    mockedAuthService.getMeRequest.mockResolvedValue(userWithPrefs);

    const store = makeStore();
    await store.dispatch(rehydrateAuth());

    expect(store.getState().auth.currentUser).toEqual(userWithPrefs);
    // F-061: the slice must never write `--app-accent` itself — ThemeProvider
    // is the single owner, fed by this state's preferences from outside the
    // reducer, so the applied accent and the AccentPicker's selection can
    // never disagree.
    expect(document.documentElement.style.getPropertyValue("--app-accent")).toBe("");
  });

  it("stores currentUser as-is when the user has no accent color preference", async () => {
    mockedAuthService.getMeRequest.mockResolvedValue(testUser);

    const store = makeStore();
    await store.dispatch(rehydrateAuth());

    expect(store.getState().auth.currentUser).toEqual(testUser);
    expect(document.documentElement.style.getPropertyValue("--app-accent")).toBe("");
  });
});

describe("shell preferences (HEL-1574)", () => {
  const withPrefs: User = {
    ...testUser,
    preferences: { accentColor: "#f97316", zoomLevels: {}, contextListWidth: 320 },
  };

  it("setAuth keeps this session's preferences when the same user arrives without any", () => {
    const store = makeStore();
    store.dispatch(setAuth({ user: withPrefs }));
    store.dispatch(setAuth({ user: { ...testUser } }));
    expect(store.getState().auth.currentUser?.preferences?.contextListWidth).toBe(320);
  });

  it("setAuth never carries preferences across to a different user", () => {
    const store = makeStore();
    store.dispatch(setAuth({ user: withPrefs }));
    store.dispatch(setAuth({ user: { ...testUser, id: "someone-else" } }));
    expect(store.getState().auth.currentUser?.preferences).toBeUndefined();
  });

  it("setAuth prefers the incoming preferences when it carries them", () => {
    const store = makeStore();
    store.dispatch(setAuth({ user: withPrefs }));
    store.dispatch(
      setAuth({
        user: {
          ...testUser,
          preferences: { accentColor: null, zoomLevels: {}, contextListWidth: 210 },
        },
      }),
    );
    expect(store.getState().auth.currentUser?.preferences?.contextListWidth).toBe(210);
  });

  it("applyShellPreferences merges only the keys sent and keeps accent and zoom", () => {
    const store = makeStore();
    store.dispatch(setAuth({ user: withPrefs }));
    store.dispatch(applyShellPreferences({ contextListCollapsed: true }));
    expect(store.getState().auth.currentUser?.preferences).toEqual({
      accentColor: "#f97316",
      zoomLevels: {},
      contextListWidth: 320,
      contextListCollapsed: true,
    });
  });

  it("an accent write afterwards keeps the shell keys", async () => {
    mockedAuthService.updateUserPreferencesRequest.mockResolvedValue({
      accentColor: "#3b82f6",
      zoomLevels: {},
    });
    const store = makeStore();
    store.dispatch(setAuth({ user: withPrefs }));
    await store.dispatch(
      updateUserPreferences({ fields: ["accentColor"], user: { accentColor: "#3b82f6" } }),
    );
    const prefs = store.getState().auth.currentUser?.preferences;
    expect(prefs?.accentColor).toBe("#3b82f6");
    expect(prefs?.contextListWidth).toBe(320);
  });

  it("applyShellPreferences is a no-op when signed out", () => {
    const store = makeStore();
    store.dispatch(applyShellPreferences({ contextListWidth: 300 }));
    expect(store.getState().auth.currentUser).toBeNull();
  });

  describe("appearance preferences (HEL-1572)", () => {
    it("applyAppearancePreferences merges the keys sent and keeps accent, zoom and shell keys", () => {
      const store = makeStore();
      store.dispatch(setAuth({ user: withPrefs }));
      store.dispatch(applyAppearancePreferences({ typeStyle: "serif", density: "compact" }));
      store.dispatch(applyAppearancePreferences({ motion: "off" }));
      expect(store.getState().auth.currentUser?.preferences).toEqual({
        accentColor: "#f97316",
        zoomLevels: {},
        contextListWidth: 320,
        typeStyle: "serif",
        density: "compact",
        motion: "off",
      });
    });

    it("a null motion removes the saved choice and leaves the other keys", () => {
      const store = makeStore();
      store.dispatch(setAuth({ user: withPrefs }));
      store.dispatch(applyAppearancePreferences({ typeStyle: "mono", motion: "full" }));
      store.dispatch(applyAppearancePreferences({ motion: null }));
      const prefs = store.getState().auth.currentUser?.preferences;
      expect(prefs).not.toHaveProperty("motion");
      expect(prefs?.typeStyle).toBe("mono");
    });

    it("round-trips the canvas style: applied locally, PATCHed as { canvas }, and kept beside the other keys", async () => {
      mockedAuthService.patchShellPreferencesRequest.mockResolvedValue({
        accentColor: null,
        zoomLevels: {},
        canvas: "grain",
      });
      const store = makeStore();
      store.dispatch(setAuth({ user: withPrefs }));
      store.dispatch(applyAppearancePreferences({ canvas: "grain" }));
      await store.dispatch(saveAppearancePreferences({ canvas: "grain" }));
      expect(mockedAuthService.patchShellPreferencesRequest).toHaveBeenLastCalledWith({
        canvas: "grain",
      });
      const prefs = store.getState().auth.currentUser?.preferences;
      expect(prefs?.canvas).toBe("grain");
      expect(prefs?.accentColor).toBe("#f97316");
      expect(prefs?.contextListWidth).toBe(320);
    });

    it("is a no-op when signed out", () => {
      const store = makeStore();
      store.dispatch(applyAppearancePreferences({ typeStyle: "serif" }));
      expect(store.getState().auth.currentUser).toBeNull();
    });

    it("saveAppearancePreferences PATCHes exactly the patch, and swallows a failure", async () => {
      mockedAuthService.patchShellPreferencesRequest.mockResolvedValue({
        accentColor: null,
        zoomLevels: {},
      });
      const store = makeStore();
      await store.dispatch(saveAppearancePreferences({ motion: null }));
      expect(mockedAuthService.patchShellPreferencesRequest).toHaveBeenCalledWith({ motion: null });
      mockedAuthService.patchShellPreferencesRequest.mockRejectedValue(new Error("offline"));
      const result = await store.dispatch(saveAppearancePreferences({ typeStyle: "mono" }));
      expect(result.type).toBe("auth/saveAppearancePreferences/fulfilled");
    });
  });
});
