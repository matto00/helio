// jest.mock factory bodies of LiveOutputColumn.test.tsx and its parts. Imports nothing: a mocked path imported here would fork mock identity.

export function outputHistoryServiceMock() {
  return {
    fetchOutputHistory: jest.fn(),
    fetchPublicOutputHistory: jest.fn(),
  };
}

export function outputServiceMock() {
  return { getOutputRows: jest.fn() };
}
