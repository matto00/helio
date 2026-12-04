import type { AgentMemoryEntry } from "../types/agentMemory";
import type { ApiTokenResponse, CreateApiTokenResponse } from "../types/apiToken";
import type { AgentPreferences } from "../types/preferences";
import type { User } from "../../auth/types/user";

export const testPreferences: AgentPreferences = {
  defaultSeriesColors: ["#ff0000"],
  defaultPanelStyle: { background: "#111111" },
  namingConventions: { titleCase: true },
  extras: { favoriteChart: "bar" },
};

export const testEntry: AgentMemoryEntry = {
  id: "mem-1",
  kind: "fact",
  content: "Prefers dark mode.",
  createdAt: "2026-08-01T00:00:00Z",
  lastUsedAt: null,
};

export const testBetaUser: User = {
  id: "user-1",
  email: "user@example.com",
  displayName: null,
  avatarUrl: null,
  createdAt: "2026-08-01T00:00:00Z",
  tier: "beta",
};

export const testApiToken: ApiTokenResponse = {
  id: "tok-1",
  name: "helio-mcp",
  createdAt: "2026-08-01T00:00:00Z",
  lastUsedAt: null,
  expiresAt: null,
};

export const testCreatedApiToken: CreateApiTokenResponse = {
  id: "tok-2",
  name: "ci-runner",
  token: "helio_pat_abc123",
  createdAt: "2026-08-02T00:00:00Z",
  expiresAt: null,
};
