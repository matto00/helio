// jest.mock factory bodies of PublicDashboardViewerPage.layout.test.tsx and its parts. Imports nothing: a mocked path imported here would fork mock identity.

export function publicDashboardServiceMock() {
  return {
    fetchPublicDashboardPanels: jest.fn(),
    fetchPublicPanelRows: jest.fn(),
    fetchPublicOutputMeta: jest.fn(),
    fetchPublicDistinctValues: jest.fn(),
    fetchPublicFormSchema: jest.fn(),
  };
}

export function FormRendererMock() {
  return {
    FormRenderer: () => {
      throw new Error("FormRenderer must not render on the public viewer");
    },
  };
}

export function panelServiceMock() {
  return {
    ...jest.requireActual("../../panels/services/panelService"),
    submitFormPanel: jest.fn(),
    fetchFormSchema: jest.fn(),
  };
}
