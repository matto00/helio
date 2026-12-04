// Bodies of the `jest.mock` factories of `PatchSetReviewPage*.test.tsx`, moved verbatim; each part keeps its own one-line
// `jest.mock(<path>, () => require(<this file>).xMock())` call.
export function dashboardServiceMock() {
  return {
    fetchDashboards: jest.fn(),
  };
}

export function panelServiceMock() {
  return {
    fetchPanels: jest.fn(),
  };
}

export function patchSetServiceMock() {
  return {
    previewPatchSet: jest.fn(),
    applyPatchSet: jest.fn(),
    undoPatchSet: jest.fn(),
  };
}
