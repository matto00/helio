// jest.mock factory bodies of AddSourceModal.test.tsx and its parts. Imports nothing: a mocked path imported here would fork mock identity.

export function connectorEntityServiceMock() {
  return {
    fetchConnectors: jest.fn().mockResolvedValue([
      {
        id: "connector-1",
        ownerId: "user-1",
        name: "Test API",
        kind: "rest_api",
        baseUrl: "https://api.example.com",
        config: { authType: "none" },
        createdAt: "2026-01-01T00:00:00Z",
        updatedAt: "2026-01-01T00:00:00Z",
        dependentCount: 0,
        pending: false,
      },
    ]),
    createConnector: jest.fn().mockResolvedValue({
      id: "connector-new",
      ownerId: "user-1",
      name: "New API",
      kind: "rest_api",
      baseUrl: "https://new.example.com",
      config: { authType: "none" },
      createdAt: "2026-01-01T00:00:00Z",
      updatedAt: "2026-01-01T00:00:00Z",
      dependentCount: 0,
      pending: false,
    }),
    updateConnector: jest.fn(),
    deleteConnector: jest.fn(),
    rotateConnectorCredential: jest.fn(),
  };
}

export function connectorServiceMock() {
  return {
    listConnectors: jest.fn().mockResolvedValue([
      {
        kind: "rest_api",
        displayName: "REST API",
        supportsIncremental: false,
        authKind: "configurable",
        requiredFields: [{ name: "url", label: "URL", secret: false }],
      },
      {
        kind: "csv",
        displayName: "CSV File",
        supportsIncremental: false,
        authKind: "none",
        requiredFields: [{ name: "path", label: "Path", secret: false }],
      },
      {
        kind: "dataset",
        displayName: "Manual",
        supportsIncremental: false,
        authKind: "none",
        requiredFields: [],
      },
      {
        kind: "sql",
        displayName: "SQL Database",
        supportsIncremental: false,
        authKind: "basic",
        requiredFields: [],
      },
      {
        kind: "text",
        displayName: "Text/Markdown",
        supportsIncremental: false,
        authKind: "none",
        requiredFields: [],
      },
      {
        kind: "pdf",
        displayName: "PDF",
        supportsIncremental: false,
        authKind: "none",
        requiredFields: [],
      },
      {
        kind: "image",
        displayName: "Image",
        supportsIncremental: false,
        authKind: "none",
        requiredFields: [],
      },
    ]),
  };
}

export function dataSourceServiceMock() {
  return {
    fetchSources: jest.fn().mockResolvedValue([]),
    createCsvSource: jest.fn(),
    createRestSource: jest.fn(),
    createTextSourceUpload: jest.fn(),
    createTextSourceUrl: jest.fn(),
    createPdfSourceUpload: jest.fn(),
    createPdfSourceUrl: jest.fn(),
    createImageSourceUpload: jest.fn(),
    createImageSourceUrl: jest.fn(),
    createStaticSource: jest.fn(),
    createSqlSource: jest.fn(),
    inferSqlSource: jest.fn(),
    inferFromCsv: jest.fn(),
    inferFromJson: jest.fn(),
    testConnection: jest.fn(),
    updateSource: jest.fn(),
    deleteSource: jest.fn(),
    refreshSource: jest.fn(),
  };
}
