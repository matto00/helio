// jest.mock factory bodies of DashboardList.test.tsx and its parts. Imports nothing: a mocked path imported here would fork mock identity.

export function dashboardFolderServiceMock() {
  return {
    fetchDashboardFolders: jest.fn().mockResolvedValue({ folders: [], assignments: [] }),
    createDashboardFolder: jest.fn(),
    updateDashboardFolder: jest.fn(),
    deleteDashboardFolder: jest.fn(),
    moveDashboardToFolder: jest.fn(),
  };
}

export function dashboardServiceMock() {
  return {
    createDashboard: jest.fn(),
    deleteDashboard: jest.fn(),
    duplicateDashboard: jest.fn(),
    fetchDashboards: jest.fn(),
    renameDashboard: jest.fn(),
    updateDashboardAppearance: jest.fn(),
    updateDashboardLayout: jest.fn(),
  };
}
