// Bodies of the `jest.mock` factories of `CommandPalette*.test.tsx`, moved verbatim; each part keeps its own one-line
// `jest.mock(<path>, () => require(<this file>).xMock())` call (the comment above each call stays with it).
export function dashboardServiceMock() {
  return {
    ...jest.requireActual("../../dashboards/services/dashboardService"),
    fetchDashboards: jest.fn(() =>
      Promise.reject(new Error("fetchDashboards: unmocked request stubbed (HEL-1600)")),
    ),
  };
}

export function pipelineServiceMock() {
  return {
    ...jest.requireActual("../../pipelines/services/pipelineService"),
    getPipelines: jest.fn(() =>
      Promise.reject(new Error("getPipelines: unmocked request stubbed (HEL-1600)")),
    ),
  };
}

export function outputServiceMock() {
  return {
    ...jest.requireActual("../../pipelines/services/outputService"),
    listAllOutputs: jest.fn(() =>
      Promise.reject(new Error("listAllOutputs: unmocked request stubbed (HEL-1600)")),
    ),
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
