// jest.mock factory bodies of PipelineSpine.test.tsx and its parts. Imports nothing: a mocked path imported here would fork mock identity.

export function pipelineServiceMock() {
  return {
    getPipelineStepCatalog: jest.fn().mockResolvedValue({ groups: [], steps: [] }),
  };
}
