// Bodies of the `jest.mock` factories of `OnboardingChecklist*.test.tsx`, moved verbatim; each part keeps its own one-line
// `jest.mock(<path>, () => require(<this file>).xMock())` call.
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
