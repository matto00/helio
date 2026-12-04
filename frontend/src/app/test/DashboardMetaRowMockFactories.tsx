// jest.mock factory bodies of DashboardMetaRow.test.tsx and its parts. Imports nothing: a mocked path imported here would fork mock identity.

export function useDashboardMetaMock() {
  return { useDashboardMeta: jest.fn() };
}

export function useMetaRowTierMock() {
  return {
    ...jest.requireActual("../dashboardMeta/useMetaRowTier"),
    useMetaRowTier: jest.fn(() => 0),
  };
}
