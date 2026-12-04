// jest.mock factory bodies of dashboardsSlice.test.ts and its parts. Imports nothing: a mocked path imported here would fork mock identity.

export function dashboardServiceMock() {
  return {
    ...jest.requireActual("../services/dashboardService"),
    fetchDashboards: jest.fn(),
  };
}
