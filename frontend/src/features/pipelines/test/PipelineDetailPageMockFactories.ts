// jest.mock factory bodies of PipelineDetailPage.test.tsx and its parts (HEL-1966). Imports nothing: a mocked path imported here would fork mock identity.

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
    // HEL-719: needed once the relocated Share button is actually opened —
    // PipelineShareDialog fetches grants when `open` flips true.
    listPipelinePermissions: jest.fn(),
    grantPipelinePermission: jest.fn(),
    revokePipelinePermission: jest.fn(),
    addPipelineRoot: jest.fn(),
    removePipelineRoot: jest.fn(),
  };
}
