// jest.mock factory bodies of PipelineMobileLayout.test.tsx and its parts. Imports nothing: a mocked path imported here would fork mock identity.

export function httpClientMock() {
  return {
    httpClient: { get: jest.fn(), post: jest.fn(), patch: jest.fn(), delete: jest.fn() },
  };
}

export function dataSourceServiceMock() {
  return {
    ...jest.requireActual("../../sources/services/dataSourceService"),
    fetchSources: jest.fn(() =>
      Promise.reject(new Error("fetchSources: unmocked request stubbed (HEL-1600)")),
    ),
  };
}

export function pipelineServiceMock() {
  return {
    fetchPipelines: jest.fn(),
    runPipeline: jest.fn(),
    fetchRunHistory: jest.fn(),
    getPipelineById: jest.fn(),
    getPipelineSteps: jest.fn(),
    updatePipeline: jest.fn(),
    updatePipelineStep: jest.fn(),
    createPipelineStep: jest.fn(),
    deletePipelineStep: jest.fn(),
    analyzePipeline: jest.fn(),
    fetchStepPreview: jest.fn(),
    getPipelineSchedule: jest.fn(),
    putPipelineSchedule: jest.fn(),
    deletePipelineSchedule: jest.fn(),
    getPipelineShapeCatalog: jest.fn(),
    getPipelineStepCatalog: jest.fn(),
    expandPipelineShape: jest.fn(),
    reorderPipelineSteps: jest.fn(),
    updatePipelineStepEnabled: jest.fn(),
    duplicatePipelineStep: jest.fn(),
    listPipelinePermissions: jest.fn(),
    grantPipelinePermission: jest.fn(),
    revokePipelinePermission: jest.fn(),
    addPipelineRoot: jest.fn(),
    removePipelineRoot: jest.fn(),
  };
}
