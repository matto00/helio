// jest.mock factory bodies of DatasetRowGridPagerAndFocusPaths.test.tsx and its parts. Imports nothing: a mocked path imported here would fork mock identity.

export function dataSourceServiceMock() {
  return {
    fetchDatasetSchema: jest.fn(),
    fetchSourceRows: jest.fn(),
    patchSourceRow: jest.fn(),
    deleteSourceRow: jest.fn(),
    appendSourceRows: jest.fn(),
  };
}
