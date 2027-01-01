// jest.mock factory bodies of App.test.tsx and its parts. Imports nothing: a mocked path imported here would fork mock identity.

export function outputServiceMock() {
  return {
    ...jest.requireActual("../../features/pipelines/services/outputService"),
    listOutputs: jest.fn(() =>
      Promise.reject(new Error("listOutputs: unmocked request stubbed (HEL-1600)")),
    ),
    getOutputById: jest.fn(() =>
      Promise.reject(new Error("getOutputById: unmocked request stubbed (HEL-1600)")),
    ),
    listAllOutputs: jest.fn(() =>
      Promise.reject(new Error("listAllOutputs: unmocked request stubbed (HEL-1600)")),
    ),
    listOutputPanels: jest.fn(() =>
      Promise.reject(new Error("listOutputPanels: unmocked request stubbed (HEL-1600)")),
    ),
    getAssertionStatus: jest.fn(() =>
      Promise.reject(new Error("getAssertionStatus: unmocked request stubbed (HEL-1600)")),
    ),
    getFilterCapabilities: jest.fn(() =>
      Promise.reject(new Error("getFilterCapabilities: unmocked request stubbed (HEL-1600)")),
    ),
    getOutputRows: jest.fn(() =>
      Promise.reject(new Error("getOutputRows: unmocked request stubbed (HEL-1600)")),
    ),
  };
}

export function alertsServiceMock() {
  return {
    ...jest.requireActual("../../features/alerts/services/alertsService"),
    fetchAlertStatus: jest.fn(() =>
      Promise.reject(new Error("fetchAlertStatus: unmocked request stubbed (HEL-1600)")),
    ),
  };
}

export function connectorEntityServiceMock() {
  return {
    ...jest.requireActual("../../features/connectors/services/connectorEntityService"),
    fetchConnectors: jest.fn(() =>
      Promise.reject(new Error("fetchConnectors: unmocked request stubbed (HEL-1600)")),
    ),
  };
}

export function connectorServiceMock() {
  return {
    ...jest.requireActual("../../features/sources/services/connectorService"),
    listConnectorBrands: jest.fn(() =>
      Promise.reject(new Error("listConnectorBrands: unmocked request stubbed (HEL-1600)")),
    ),
  };
}

export function dashboardFolderServiceMock() {
  return {
    fetchDashboardFolders: jest.fn().mockResolvedValue({ folders: [], assignments: [] }),
    createDashboardFolder: jest.fn(),
    updateDashboardFolder: jest.fn(),
    deleteDashboardFolder: jest.fn(),
    moveDashboardToFolder: jest.fn(),
  };
}

export function resourceFolderServiceMock() {
  return {
    fetchResourceFolders: jest.fn().mockResolvedValue({ folders: [], assignments: [] }),
    createResourceFolder: jest.fn(),
    updateResourceFolder: jest.fn(),
    deleteResourceFolder: jest.fn(),
    moveResourceToFolder: jest.fn(),
  };
}

export function pipelineScheduleListServiceMock() {
  return {
    fetchPipelineScheduleList: jest.fn().mockResolvedValue({ items: [], sources: [] }),
  };
}

export function dashboardServiceMock() {
  return {
    fetchDashboards: jest.fn(),
    updateDashboardAppearance: jest.fn(),
    updateDashboardLayout: jest.fn(),
  };
}

export function panelServiceMock() {
  return {
    fetchPanels: jest.fn(),
    updatePanelAppearance: jest.fn(),
    updatePanelBinding: jest.fn(),
    updatePanelsBatch: jest.fn().mockResolvedValue({ panels: [] }),
  };
}

export function dataSourceServiceMock() {
  return {
    fetchSources: jest.fn().mockResolvedValue([]),
  };
}

export function pipelineServiceMock() {
  return {
    getPipelines: jest.fn().mockResolvedValue([]),
  };
}

export function assistantConversationsServiceMock() {
  return {
    listConversations: jest.fn().mockResolvedValue([]),
    getConversation: jest.fn(),
    updateConversation: jest.fn(),
  };
}

export function authServiceMock() {
  return {
    getMeRequest: jest.fn().mockResolvedValue({
      id: "test-user",
      email: "test@example.com",
      displayName: null,
      avatarUrl: null,
      createdAt: "2026-01-01T00:00:00Z",
    }),
    logoutRequest: jest.fn().mockResolvedValue(undefined),
    oauthCallbackRequest: jest.fn(),
  };
}
