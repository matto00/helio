// Bodies of the `jest.mock` factories of `settingsSlice*.test.ts`, moved verbatim; each part keeps its own one-line
// `jest.mock(<path>, () => require(<this file>).xMock())` call.
export function settingsServiceMock() {
  return {
    getPreferences: jest.fn(),
    putPreferences: jest.fn(),
    listAgentMemory: jest.fn(),
    deleteAgentMemoryEntry: jest.fn(),
    clearAgentMemory: jest.fn(),
    requestBetaAccess: jest.fn(),
    redeemInviteCode: jest.fn(),
  };
}

export function apiTokenServiceMock() {
  return {
    listApiTokens: jest.fn(),
    createApiToken: jest.fn(),
    revokeApiToken: jest.fn(),
  };
}
