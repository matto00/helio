// jest.mock factory bodies of LiveOutputColumn.parity.test.tsx and its parts. Imports nothing: a mocked path imported here would fork mock identity.

export function outputHistoryServiceMock() {
  return {
    fetchOutputHistory: jest.fn(),
    fetchPublicOutputHistory: jest.fn(),
  };
}

export function pipelineRunFanoutMock() {
  return {
    subscribeToPipelineTerminal: jest.fn(() => jest.fn()),
  };
}
