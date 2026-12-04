// jest.mock factory bodies of OutputHistoryModal.test.tsx and its parts. Imports nothing: a mocked path imported here would fork mock identity.

export function outputHistoryServiceMock() {
  return {
    fetchOutputHistory: jest.fn(),
    fetchHistoryPointRows: jest.fn(),
  };
}
