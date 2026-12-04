import { createAsyncThunk } from "@reduxjs/toolkit";
import { isAxiosError } from "axios";

import {
  clearAgentMemory as clearAgentMemoryRequest,
  deleteAgentMemoryEntry as deleteAgentMemoryEntryRequest,
  getPreferences,
  listAgentMemory,
  putPreferences,
  redeemInviteCode as redeemInviteCodeRequest,
  requestBetaAccess as requestBetaAccessRequest,
} from "../services/settingsService";
// HEL-727: the `/api/tokens` HTTP wrappers live in their own
// `apiTokenService.ts` (design.md decision — same reasoning that already put
// the MFA HTTP calls in `authService.ts` rather than here), but the
// "Personal access tokens" section's own loading/error state follows this
// feature's own settingsSlice layout, same as every other sibling sub-tree.
import {
  createApiToken as createApiTokenRequest,
  listApiTokens,
  revokeApiToken as revokeApiTokenRequest,
} from "../services/apiTokenService";
// HEL-702: the MFA HTTP wrappers live in `authService.ts` (task 3.2 — they
// hang off `/api/auth/mfa/*`), but the Settings "Security" section's own
// loading/error state follows this feature's own settingsSlice layout
// (design.md D7), so this slice imports them directly rather than
// duplicating request plumbing into `settingsService.ts`.
import {
  mfaConfirmRequest,
  mfaDisableRequest,
  mfaEnrollRequest,
  mfaRegenerateRequest,
  mfaStatusRequest,
} from "../../auth/services/authService";
import { setAuth } from "../../auth/state/authSlice";
import type { AgentMemoryEntry } from "../types/agentMemory";
import type { ApiTokenResponse, CreateApiTokenResponse } from "../types/apiToken";
import type { AgentPreferences, PutAgentPreferencesRequest } from "../types/preferences";
import type {
  MfaBackupCodesResponse,
  MfaEnrollResponse,
  MfaStatusResponse,
  User,
} from "../../auth/types/user";
import { dispatchIfSameSession, getSessionEpoch } from "../../../shared/session/sessionEpoch";

/** Matches `pipelinesSlice.ts`'s existing error-extraction
 *  pattern: the backend's `ErrorResponse(message)` always uses the `message`
 *  field name. Duplicated per-slice rather than extracted to a shared
 *  helper, matching existing house style. */
function extractErrorMessage(err: unknown, fallback: string): string {
  if (isAxiosError(err) && typeof err.response?.data?.message === "string") {
    return err.response.data.message;
  }
  return fallback;
}

export const fetchPreferences = createAsyncThunk<AgentPreferences, void, { rejectValue: string }>(
  "settings/fetchPreferences",
  async (_, { rejectWithValue }) => {
    try {
      return await getPreferences();
    } catch (err: unknown) {
      return rejectWithValue(extractErrorMessage(err, "Failed to load preferences."));
    }
  },
);

/** Callers are responsible for sending the complete, merged object for every
 *  field they want preserved (design.md Decision 4) — this thunk is a thin
 *  passthrough to `putPreferences`. */
export const savePreferences = createAsyncThunk<
  AgentPreferences,
  PutAgentPreferencesRequest,
  { rejectValue: string }
>("settings/savePreferences", async (request, { rejectWithValue }) => {
  try {
    return await putPreferences(request);
  } catch (err: unknown) {
    return rejectWithValue(extractErrorMessage(err, "Failed to save preferences."));
  }
});

export const fetchAgentMemory = createAsyncThunk<AgentMemoryEntry[], void, { rejectValue: string }>(
  "settings/fetchAgentMemory",
  async (_, { rejectWithValue }) => {
    try {
      return await listAgentMemory();
    } catch (err: unknown) {
      return rejectWithValue(extractErrorMessage(err, "Failed to load agent memory."));
    }
  },
);

export const deleteAgentMemoryEntryThunk = createAsyncThunk<
  string,
  string,
  { rejectValue: string }
>("settings/deleteAgentMemoryEntry", async (id, { rejectWithValue }) => {
  try {
    await deleteAgentMemoryEntryRequest(id);
    return id;
  } catch (err: unknown) {
    return rejectWithValue(extractErrorMessage(err, "Failed to delete memory entry."));
  }
});

export const clearAgentMemoryThunk = createAsyncThunk<void, void, { rejectValue: string }>(
  "settings/clearAgentMemory",
  async (_, { rejectWithValue }) => {
    try {
      await clearAgentMemoryRequest();
    } catch (err: unknown) {
      return rejectWithValue(extractErrorMessage(err, "Failed to clear agent memory."));
    }
  },
);

// ── MFA "Security" section (HEL-702, design.md D7) ──────────────────────────

export const fetchMfaStatus = createAsyncThunk<MfaStatusResponse, void, { rejectValue: string }>(
  "settings/fetchMfaStatus",
  async (_, { rejectWithValue }) => {
    try {
      return await mfaStatusRequest();
    } catch (err: unknown) {
      return rejectWithValue(extractErrorMessage(err, "Failed to load MFA status."));
    }
  },
);

/** HEL-704: `POST /api/beta-access/request` — no payload, no success value; the endpoint's
 *  error status (503 unconfigured / 429 cooldown / 409 not-eligible) surfaces via
 *  `extractErrorMessage`, same as every other thunk in this slice. */
export const requestBetaAccessThunk = createAsyncThunk<void, void, { rejectValue: string }>(
  "settings/requestBetaAccess",
  async (_, { rejectWithValue }) => {
    try {
      await requestBetaAccessRequest();
    } catch (err: unknown) {
      return rejectWithValue(extractErrorMessage(err, "Failed to request Beta access."));
    }
  },
);

export const startMfaEnrollment = createAsyncThunk<
  MfaEnrollResponse,
  void,
  { rejectValue: string }
>("settings/startMfaEnrollment", async (_, { rejectWithValue }) => {
  try {
    return await mfaEnrollRequest();
  } catch (err: unknown) {
    return rejectWithValue(extractErrorMessage(err, "Failed to start enrollment."));
  }
});

export const confirmMfaEnrollment = createAsyncThunk<
  MfaBackupCodesResponse,
  string,
  { rejectValue: string }
>("settings/confirmMfaEnrollment", async (code, { rejectWithValue }) => {
  try {
    return await mfaConfirmRequest(code);
  } catch (err: unknown) {
    return rejectWithValue(extractErrorMessage(err, "Invalid code. Please try again."));
  }
});

export const regenerateMfaBackupCodes = createAsyncThunk<
  MfaBackupCodesResponse,
  string,
  { rejectValue: string }
>("settings/regenerateMfaBackupCodes", async (code, { rejectWithValue }) => {
  try {
    return await mfaRegenerateRequest(code);
  } catch (err: unknown) {
    return rejectWithValue(extractErrorMessage(err, "Invalid code. Please try again."));
  }
});

export const disableMfa = createAsyncThunk<void, string, { rejectValue: string }>(
  "settings/disableMfa",
  async (code, { rejectWithValue }) => {
    try {
      await mfaDisableRequest(code);
    } catch (err: unknown) {
      return rejectWithValue(extractErrorMessage(err, "Invalid code. Please try again."));
    }
  },
);

/** HEL-704: `POST /api/beta-access/redeem` — on success, dispatches `setAuth({ user })` with the
 *  endpoint's returned (now `tier: "beta"`) user so tier-gated UI unlocks immediately, without a
 *  re-login (settings-beta-access-ui spec). On failure (invalid/used/foreign code, or a non-free
 *  caller), the auth slice is left untouched and the inline error is shown instead. */
export const redeemInviteCodeThunk = createAsyncThunk<User, string, { rejectValue: string }>(
  "settings/redeemInviteCode",
  async (code, { dispatch, rejectWithValue }) => {
    try {
      const startEpoch = getSessionEpoch();
      const user = await redeemInviteCodeRequest(code);
      // HEL-1634: a redeem that lands after a sign-out must not replace the NEXT user's identity.
      dispatchIfSameSession(dispatch, startEpoch, setAuth({ user }));
      return user;
    } catch (err: unknown) {
      return rejectWithValue(extractErrorMessage(err, "Invalid or already-used invite code"));
    }
  },
);

export const fetchApiTokens = createAsyncThunk<ApiTokenResponse[], void, { rejectValue: string }>(
  "settings/fetchApiTokens",
  async (_, { rejectWithValue }) => {
    try {
      return await listApiTokens();
    } catch (err: unknown) {
      return rejectWithValue(extractErrorMessage(err, "Failed to load personal access tokens."));
    }
  },
);

/** Takes the token's name and creates it (design.md non-goals: no expiration/
 *  scoping UI, so this thunk never sends `expiresInDays`/`scopedPipelineIds`). */
export const createApiTokenThunk = createAsyncThunk<
  CreateApiTokenResponse,
  string,
  { rejectValue: string }
>("settings/createApiToken", async (name, { rejectWithValue }) => {
  try {
    return await createApiTokenRequest({ name });
  } catch (err: unknown) {
    return rejectWithValue(extractErrorMessage(err, "Failed to create token."));
  }
});

export const revokeApiTokenThunk = createAsyncThunk<string, string, { rejectValue: string }>(
  "settings/revokeApiToken",
  async (id, { rejectWithValue }) => {
    try {
      await revokeApiTokenRequest(id);
      return id;
    } catch (err: unknown) {
      return rejectWithValue(extractErrorMessage(err, "Failed to revoke token."));
    }
  },
);
