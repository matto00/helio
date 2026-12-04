import { createSlice } from "@reduxjs/toolkit";

import { initialState } from "./settingsSliceState";
import type { SettingsState } from "./settingsSliceState";
import {
  clearAgentMemoryThunk,
  confirmMfaEnrollment,
  createApiTokenThunk,
  deleteAgentMemoryEntryThunk,
  disableMfa,
  fetchAgentMemory,
  fetchApiTokens,
  fetchMfaStatus,
  fetchPreferences,
  redeemInviteCodeThunk,
  regenerateMfaBackupCodes,
  requestBetaAccessThunk,
  revokeApiTokenThunk,
  savePreferences,
  startMfaEnrollment,
} from "./settingsThunks";

// The original module path is a facade: the state types and initial state live in `settingsSliceState.ts`, the
// thunks in `settingsThunks.ts`; every former export is re-exported here so no importer changes.
export {
  clearAgentMemoryThunk,
  confirmMfaEnrollment,
  createApiTokenThunk,
  deleteAgentMemoryEntryThunk,
  disableMfa,
  fetchAgentMemory,
  fetchApiTokens,
  fetchMfaStatus,
  fetchPreferences,
  redeemInviteCodeThunk,
  regenerateMfaBackupCodes,
  requestBetaAccessThunk,
  revokeApiTokenThunk,
  savePreferences,
  startMfaEnrollment,
};

const settingsSlice = createSlice({
  name: "settings",
  initialState,
  reducers: {
    /** Closes the enroll modal / resets its per-attempt error state — called
     *  on cancel and after the one-time backup codes have been acknowledged. */
    dismissMfaEnrollment(state) {
      state.mfa.enrollStatus = "idle";
      state.mfa.enrollError = null;
      state.mfa.enrollment = null;
      state.mfa.confirmStatus = "idle";
      state.mfa.confirmError = null;
    },
    /** Clears the one-time backup-codes display (confirm or regenerate) once
     *  the user has acknowledged/copied them. */
    dismissMfaBackupCodes(state) {
      state.mfa.backupCodes = null;
    },
    /** Closes the shown-once token reveal panel once the user has
     *  acknowledged/copied it. Deliberately does NOT touch `apiTokens.items`
     *  — that update already happened, atomically, in
     *  `createApiTokenThunk.fulfilled` (design.md "Shown-once reveal"). */
    dismissCreatedApiToken(state) {
      state.apiTokens.createdToken = null;
    },
  },
  extraReducers: (builder) => {
    builder
      .addCase(fetchPreferences.pending, (state) => {
        state.preferences.status = "loading";
        state.preferences.error = null;
      })
      .addCase(fetchPreferences.fulfilled, (state, action) => {
        state.preferences.data = action.payload;
        state.preferences.status = "succeeded";
        state.preferences.error = null;
      })
      .addCase(fetchPreferences.rejected, (state, action) => {
        state.preferences.status = "failed";
        state.preferences.error = action.payload ?? "Failed to load preferences.";
      })
      .addCase(savePreferences.pending, (state) => {
        state.preferences.saveStatus = "loading";
        state.preferences.saveError = null;
      })
      .addCase(savePreferences.fulfilled, (state, action) => {
        state.preferences.data = action.payload;
        state.preferences.saveStatus = "succeeded";
        state.preferences.saveError = null;
      })
      .addCase(savePreferences.rejected, (state, action) => {
        state.preferences.saveStatus = "failed";
        state.preferences.saveError = action.payload ?? "Failed to save preferences.";
      })
      .addCase(fetchAgentMemory.pending, (state) => {
        state.agentMemory.status = "loading";
        state.agentMemory.error = null;
      })
      .addCase(fetchAgentMemory.fulfilled, (state, action) => {
        state.agentMemory.items = action.payload;
        state.agentMemory.status = "succeeded";
        state.agentMemory.error = null;
      })
      .addCase(fetchAgentMemory.rejected, (state, action) => {
        state.agentMemory.status = "failed";
        state.agentMemory.error = action.payload ?? "Failed to load agent memory.";
      })
      .addCase(deleteAgentMemoryEntryThunk.pending, (state, action) => {
        const id = action.meta.arg;
        state.agentMemory.deleteStatus[id] = "loading";
        state.agentMemory.deleteError[id] = null;
      })
      .addCase(deleteAgentMemoryEntryThunk.fulfilled, (state, action) => {
        const id = action.payload;
        state.agentMemory.items = state.agentMemory.items.filter((entry) => entry.id !== id);
        state.agentMemory.deleteStatus[id] = "succeeded";
        state.agentMemory.deleteError[id] = null;
      })
      .addCase(deleteAgentMemoryEntryThunk.rejected, (state, action) => {
        const id = action.meta.arg;
        state.agentMemory.deleteStatus[id] = "failed";
        state.agentMemory.deleteError[id] = action.payload ?? "Failed to delete memory entry.";
      })
      .addCase(clearAgentMemoryThunk.pending, (state) => {
        state.agentMemory.clearStatus = "loading";
        state.agentMemory.clearError = null;
      })
      .addCase(clearAgentMemoryThunk.fulfilled, (state) => {
        state.agentMemory.items = [];
        state.agentMemory.clearStatus = "succeeded";
        state.agentMemory.clearError = null;
      })
      .addCase(clearAgentMemoryThunk.rejected, (state, action) => {
        state.agentMemory.clearStatus = "failed";
        state.agentMemory.clearError = action.payload ?? "Failed to clear agent memory.";
      })
      .addCase(fetchMfaStatus.pending, (state) => {
        state.mfa.status = "loading";
        state.mfa.error = null;
      })
      .addCase(fetchMfaStatus.fulfilled, (state, action) => {
        state.mfa.status = "succeeded";
        state.mfa.error = null;
        state.mfa.enabled = action.payload.enabled;
        state.mfa.verifiedAt = action.payload.verifiedAt;
        state.mfa.backupCodesRemaining = action.payload.backupCodesRemaining;
      })
      .addCase(fetchMfaStatus.rejected, (state, action) => {
        state.mfa.status = "failed";
        state.mfa.error = action.payload ?? "Failed to load MFA status.";
      })
      .addCase(startMfaEnrollment.pending, (state) => {
        state.mfa.enrollStatus = "loading";
        state.mfa.enrollError = null;
      })
      .addCase(startMfaEnrollment.fulfilled, (state, action) => {
        state.mfa.enrollStatus = "succeeded";
        state.mfa.enrollError = null;
        state.mfa.enrollment = action.payload;
      })
      .addCase(startMfaEnrollment.rejected, (state, action) => {
        state.mfa.enrollStatus = "failed";
        state.mfa.enrollError = action.payload ?? "Failed to start enrollment.";
      })
      .addCase(confirmMfaEnrollment.pending, (state) => {
        state.mfa.confirmStatus = "loading";
        state.mfa.confirmError = null;
      })
      .addCase(confirmMfaEnrollment.fulfilled, (state, action) => {
        state.mfa.confirmStatus = "succeeded";
        state.mfa.confirmError = null;
        state.mfa.enrollment = null;
        state.mfa.enabled = true;
        state.mfa.verifiedAt = new Date().toISOString();
        state.mfa.backupCodesRemaining = action.payload.backupCodes.length;
        state.mfa.backupCodes = action.payload.backupCodes;
      })
      .addCase(confirmMfaEnrollment.rejected, (state, action) => {
        state.mfa.confirmStatus = "failed";
        state.mfa.confirmError = action.payload ?? "Invalid code. Please try again.";
      })
      .addCase(regenerateMfaBackupCodes.pending, (state) => {
        state.mfa.regenerateStatus = "loading";
        state.mfa.regenerateError = null;
      })
      .addCase(regenerateMfaBackupCodes.fulfilled, (state, action) => {
        state.mfa.regenerateStatus = "succeeded";
        state.mfa.regenerateError = null;
        state.mfa.backupCodesRemaining = action.payload.backupCodes.length;
        state.mfa.backupCodes = action.payload.backupCodes;
      })
      .addCase(regenerateMfaBackupCodes.rejected, (state, action) => {
        state.mfa.regenerateStatus = "failed";
        state.mfa.regenerateError = action.payload ?? "Invalid code. Please try again.";
      })
      .addCase(disableMfa.pending, (state) => {
        state.mfa.disableStatus = "loading";
        state.mfa.disableError = null;
      })
      .addCase(disableMfa.fulfilled, (state) => {
        state.mfa.disableStatus = "succeeded";
        state.mfa.disableError = null;
        state.mfa.enabled = false;
        state.mfa.verifiedAt = null;
        state.mfa.backupCodesRemaining = 0;
        state.mfa.backupCodes = null;
      })
      .addCase(disableMfa.rejected, (state, action) => {
        state.mfa.disableStatus = "failed";
        state.mfa.disableError = action.payload ?? "Invalid code. Please try again.";
      })
      .addCase(requestBetaAccessThunk.pending, (state) => {
        state.betaAccess.requestStatus = "loading";
        state.betaAccess.requestError = null;
      })
      .addCase(requestBetaAccessThunk.fulfilled, (state) => {
        state.betaAccess.requestStatus = "succeeded";
        state.betaAccess.requestError = null;
      })
      .addCase(requestBetaAccessThunk.rejected, (state, action) => {
        state.betaAccess.requestStatus = "failed";
        state.betaAccess.requestError = action.payload ?? "Failed to request Beta access.";
      })
      .addCase(redeemInviteCodeThunk.pending, (state) => {
        state.betaAccess.redeemStatus = "loading";
        state.betaAccess.redeemError = null;
      })
      .addCase(redeemInviteCodeThunk.fulfilled, (state) => {
        state.betaAccess.redeemStatus = "succeeded";
        state.betaAccess.redeemError = null;
      })
      .addCase(redeemInviteCodeThunk.rejected, (state, action) => {
        state.betaAccess.redeemStatus = "failed";
        state.betaAccess.redeemError = action.payload ?? "Invalid or already-used invite code";
      })
      .addCase(fetchApiTokens.pending, (state) => {
        state.apiTokens.status = "loading";
        state.apiTokens.error = null;
      })
      .addCase(fetchApiTokens.fulfilled, (state, action) => {
        state.apiTokens.items = action.payload;
        state.apiTokens.status = "succeeded";
        state.apiTokens.error = null;
      })
      .addCase(fetchApiTokens.rejected, (state, action) => {
        state.apiTokens.status = "failed";
        state.apiTokens.error = action.payload ?? "Failed to load personal access tokens.";
      })
      .addCase(createApiTokenThunk.pending, (state) => {
        state.apiTokens.createStatus = "loading";
        state.apiTokens.createError = null;
      })
      .addCase(createApiTokenThunk.fulfilled, (state, action) => {
        state.apiTokens.createStatus = "succeeded";
        state.apiTokens.createError = null;
        // design.md "Shown-once reveal": both effects happen in this SAME
        // reducer, atomically -- (1) set `createdToken` (drives the reveal
        // panel) and (2) append the response's metadata (everything but the
        // raw `token`) to `items`, client-side, no extra GET, so the new
        // token is already present in the list underneath the reveal panel
        // as an outcome of creation itself, not gated behind "Done".
        state.apiTokens.createdToken = action.payload;
        state.apiTokens.items.push({
          id: action.payload.id,
          name: action.payload.name,
          createdAt: action.payload.createdAt,
          lastUsedAt: null,
          expiresAt: action.payload.expiresAt,
        });
      })
      .addCase(createApiTokenThunk.rejected, (state, action) => {
        state.apiTokens.createStatus = "failed";
        state.apiTokens.createError = action.payload ?? "Failed to create token.";
      })
      .addCase(revokeApiTokenThunk.pending, (state, action) => {
        const id = action.meta.arg;
        state.apiTokens.revokeStatus[id] = "loading";
        state.apiTokens.revokeError[id] = null;
      })
      .addCase(revokeApiTokenThunk.fulfilled, (state, action) => {
        const id = action.payload;
        state.apiTokens.items = state.apiTokens.items.filter((token) => token.id !== id);
        state.apiTokens.revokeStatus[id] = "succeeded";
        state.apiTokens.revokeError[id] = null;
      })
      .addCase(revokeApiTokenThunk.rejected, (state, action) => {
        const id = action.meta.arg;
        state.apiTokens.revokeStatus[id] = "failed";
        state.apiTokens.revokeError[id] = action.payload ?? "Failed to revoke token.";
      });
  },
});

export type { SettingsState };
export const { dismissMfaEnrollment, dismissMfaBackupCodes, dismissCreatedApiToken } =
  settingsSlice.actions;
export const settingsReducer = settingsSlice.reducer;
