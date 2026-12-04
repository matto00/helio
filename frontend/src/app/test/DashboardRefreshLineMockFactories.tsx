// jest.mock factory bodies of DashboardRefreshLine.test.tsx and its parts. Imports nothing: a mocked path imported here would fork mock identity.

export function panelStatusServiceMock() {
  return {
    fetchDashboardPanelStatus: jest.fn(() => new Promise(() => {})),
  };
}

export function useDashboardMetaMock() {
  return { useDashboardMeta: jest.fn() };
}
