// jest.mock factory bodies of showDashboardPanels.test.ts and its parts. Imports nothing: a mocked path imported here would fork mock identity.

export function panelServiceMock() {
  return { fetchPanels: jest.fn() };
}

export function dashboardChangesServiceMock() {
  return { fetchDashboardChanges: jest.fn() };
}

export function authServiceMock() {
  return {
    patchDashboardTabsRequest: jest.fn().mockResolvedValue(undefined),
  };
}
