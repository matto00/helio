import type { AgentMemoryEntry } from "../types/agentMemory";
import type { ApiTokenResponse, CreateApiTokenResponse } from "../types/apiToken";
import type { AgentPreferences } from "../types/preferences";
import type { MfaEnrollResponse } from "../../auth/types/user";

export type AsyncStatus = "idle" | "loading" | "succeeded" | "failed";

export interface PreferencesState {
  data: AgentPreferences | null;
  status: AsyncStatus;
  error: string | null;
  saveStatus: AsyncStatus;
  saveError: string | null;
}

export interface AgentMemoryState {
  items: AgentMemoryEntry[];
  status: AsyncStatus;
  error: string | null;
  /** Keyed by entry id — mirrors `pipelinesSlice.ts`'s per-id `stepsStatus`/
   *  `stepsError` shape so one entry's failed delete never clobbers
   *  another's in-flight state. */
  deleteStatus: Record<string, AsyncStatus>;
  deleteError: Record<string, string | null>;
  clearStatus: AsyncStatus;
  clearError: string | null;
}

/** HEL-702 design.md D7: the Settings "Security" section's state, following
 *  this slice's existing per-sub-tree async-status shape. `enrollment` and
 *  `backupCodes` are transient UI state for the enroll modal / one-time
 *  backup-codes display — never persisted, cleared by `dismissMfaEnrollment`
 *  / `dismissMfaBackupCodes`. */
export interface MfaState {
  status: AsyncStatus;
  error: string | null;
  enabled: boolean;
  verifiedAt: string | null;
  backupCodesRemaining: number;

  enrollStatus: AsyncStatus;
  enrollError: string | null;
  enrollment: MfaEnrollResponse | null;

  confirmStatus: AsyncStatus;
  confirmError: string | null;

  /** Set once, by confirm or regenerate — plaintext, shown to the user
   *  exactly once (design.md D6). */
  backupCodes: string[] | null;

  regenerateStatus: AsyncStatus;
  regenerateError: string | null;

  disableStatus: AsyncStatus;
  disableError: string | null;
}

/** HEL-704: request-access and redeem are independent actions a `free`-tier user can trigger
 *  from the same Settings section — separate status/error pairs so one in-flight/failed action
 *  never clobbers the other's UI state. */
export interface BetaAccessState {
  requestStatus: AsyncStatus;
  requestError: string | null;
  redeemStatus: AsyncStatus;
  redeemError: string | null;
}

/** HEL-727: the Settings "Personal access tokens" section's state, following
 *  this slice's existing per-sub-tree async-status shape. `createdToken` is
 *  transient shown-once UI state (the raw token value) -- never persisted,
 *  cleared by `dismissCreatedApiToken` (mirrors `mfa.backupCodes`). `revokeStatus`/
 *  `revokeError` are keyed by token id (mirrors `agentMemory.deleteStatus`/
 *  `deleteError`'s per-id shape) so one row's failed revoke never clobbers
 *  another's in-flight state. */
export interface ApiTokensState {
  items: ApiTokenResponse[];
  status: AsyncStatus;
  error: string | null;
  createStatus: AsyncStatus;
  createError: string | null;
  createdToken: CreateApiTokenResponse | null;
  revokeStatus: Record<string, AsyncStatus>;
  revokeError: Record<string, string | null>;
}

/** design.md Decision 1: one `settingsSlice` holding preferences and agent
 *  memory as two sibling sub-trees, not two separate slices. HEL-702 adds `mfa`, HEL-704 adds
 *  `betaAccess`, and HEL-727 adds `apiTokens` as further siblings, same convention. */
export interface SettingsState {
  preferences: PreferencesState;
  agentMemory: AgentMemoryState;
  mfa: MfaState;
  betaAccess: BetaAccessState;
  apiTokens: ApiTokensState;
}

export const initialState: SettingsState = {
  preferences: {
    data: null,
    status: "idle",
    error: null,
    saveStatus: "idle",
    saveError: null,
  },
  agentMemory: {
    items: [],
    status: "idle",
    error: null,
    deleteStatus: {},
    deleteError: {},
    clearStatus: "idle",
    clearError: null,
  },
  mfa: {
    status: "idle",
    error: null,
    enabled: false,
    verifiedAt: null,
    backupCodesRemaining: 0,
    enrollStatus: "idle",
    enrollError: null,
    enrollment: null,
    confirmStatus: "idle",
    confirmError: null,
    backupCodes: null,
    regenerateStatus: "idle",
    regenerateError: null,
    disableStatus: "idle",
    disableError: null,
  },
  betaAccess: {
    requestStatus: "idle",
    requestError: null,
    redeemStatus: "idle",
    redeemError: null,
  },
  apiTokens: {
    items: [],
    status: "idle",
    error: null,
    createStatus: "idle",
    createError: null,
    createdToken: null,
    revokeStatus: {},
    revokeError: {},
  },
};
