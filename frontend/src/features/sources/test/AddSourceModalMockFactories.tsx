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

function brand(
  id: string,
  displayName: string,
  transport: string,
  authTypes: string[],
  iconKey: string,
) {
  return {
    id,
    displayName,
    kind: id,
    transport,
    authTypes,
    icon: { type: "generic", key: iconKey },
  };
}

export function connectorServiceMock() {
  return {
    listConnectorBrands: jest
      .fn()
      .mockResolvedValue([
        brand("rest_api", "REST API", "http", ["none", "bearer", "api_key"], "globe"),
        brand("csv", "CSV File", "file", ["none"], "file-spreadsheet"),
        brand("dataset", "Manual", "manual", ["none"], "table"),
        brand("sql", "SQL Database", "sql", ["basic"], "database"),
        brand("text", "Text/Markdown", "file", ["none"], "file-text"),
        brand("pdf", "PDF", "file", ["none"], "file"),
        brand("image", "Image", "file", ["none"], "image"),
        brand("bigquery", "Google BigQuery", "http", ["service_account"], "warehouse"),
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
    createBigQuerySource: jest.fn(),
    inferBigQuerySource: jest.fn(),
    inferFromCsv: jest.fn(),
    inferFromJson: jest.fn(),
    testConnection: jest.fn(),
    updateSource: jest.fn(),
    deleteSource: jest.fn(),
    refreshSource: jest.fn(),
  };
}
