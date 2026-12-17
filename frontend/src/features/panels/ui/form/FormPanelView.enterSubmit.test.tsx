// HEL-1880 — an Enter submit leaves focus in the input while the request is in flight; the success
// branch must not let the later focus move touch the (now reset) field and show "Note is required"
// next to "The row was added.". jsdom Enter never submits, so each test focuses the input and fires
// `submit` on the form with focus still inside it, which is what a browser does on Enter.

import { fireEvent, screen, waitFor } from "@testing-library/react";
import { FormPanelView } from "./FormPanelView";
import { fetchDatasetSchema as fetchDatasetSchemaRequest } from "../../../sources/services/dataSourceService";
import { submitFormPanel as submitFormPanelRequest } from "../../services/panelService";
import { renderWithStore, config, schemaFields } from "../../test/FormPanelViewHelpers";

jest.mock("../../../sources/services/dataSourceService", () => ({
  fetchDatasetSchema: jest.fn(),
  fetchFieldAggregate: jest.fn(),
}));

jest.mock("../../services/panelService", () => ({
  submitFormPanel: jest.fn(),
  parseFieldErrors: jest.requireActual("../../services/panelService").parseFieldErrors,
}));

jest.mock("../../../pipelines/services/pipelineService", () => ({
  ...jest.requireActual("../../../pipelines/services/pipelineService"),
  runPipeline: jest.fn(),
}));

const fetchDatasetSchemaMock = jest.mocked(fetchDatasetSchemaRequest);
const submitFormPanelMock = jest.mocked(submitFormPanelRequest);

const okResponse = {
  rows: [{ id: "r1", seq: 0, updatedAt: "now" }],
  updatedAt: "now",
  deniedPipelines: [],
};

async function renderReady() {
  fetchDatasetSchemaMock.mockResolvedValueOnce({ fields: schemaFields });
  renderWithStore(
    <FormPanelView formOwnerId="user-1" title="My form" panelId="panel-1" config={config} />,
  );
  return screen.findByRole("form", { name: "My form" });
}

describe("FormPanelView Enter submit (HEL-1880)", () => {
  beforeEach(() => {
    fetchDatasetSchemaMock.mockReset();
    submitFormPanelMock.mockReset();
  });

  it("Enter in a filled field: success shows no field error and focus lands on Submit", async () => {
    submitFormPanelMock.mockResolvedValueOnce(okResponse);
    const form = await renderReady();
    const note = screen.getByRole("textbox", { name: "Note" });
    note.focus();
    expect(note).toHaveFocus();
    fireEvent.change(note, { target: { value: "hello" } });

    fireEvent.submit(form);

    await waitFor(() => expect(screen.getByRole("status")).toHaveTextContent("The row was added."));
    await waitFor(() => expect(screen.getByRole("button", { name: "Submit" })).toHaveFocus());
    expect(screen.queryByText("Note is required")).not.toBeInTheDocument();
    expect(screen.getByRole("textbox", { name: "Note" })).not.toHaveAttribute(
      "aria-invalid",
      "true",
    );
  });

  it("click submit (button focused) is unchanged: no field error after success", async () => {
    submitFormPanelMock.mockResolvedValueOnce(okResponse);
    await renderReady();
    fireEvent.change(screen.getByRole("textbox", { name: "Note" }), { target: { value: "hello" } });
    const submitButton = screen.getByRole("button", { name: "Submit" });
    submitButton.focus();
    expect(submitButton).toHaveFocus();

    fireEvent.click(submitButton);

    await waitFor(() => expect(screen.getByRole("status")).toHaveTextContent("The row was added."));
    await waitFor(() => expect(submitButton).toHaveFocus());
    expect(screen.queryByText("Note is required")).not.toBeInTheDocument();
  });

  it("a field left after the success still reports its error", async () => {
    submitFormPanelMock.mockResolvedValueOnce(okResponse);
    const form = await renderReady();
    const note = screen.getByRole("textbox", { name: "Note" });
    note.focus();
    fireEvent.change(note, { target: { value: "hello" } });
    fireEvent.submit(form);
    await waitFor(() => expect(screen.getByRole("status")).toHaveTextContent("The row was added."));
    await waitFor(() => expect(screen.getByRole("button", { name: "Submit" })).toHaveFocus());

    const again = screen.getByRole("textbox", { name: "Note" });
    again.focus();
    fireEvent.blur(again);

    expect(await screen.findByText("Note is required")).toBeInTheDocument();
  });

  it("Enter on an empty required field sends no request and shows no success status", async () => {
    const form = await renderReady();
    const note = screen.getByRole("textbox", { name: "Note" });
    note.focus();

    fireEvent.submit(form);

    expect((await screen.findAllByText(/Note is required/)).length).toBeGreaterThan(0);
    expect(submitFormPanelMock).not.toHaveBeenCalled();
    expect(screen.getByRole("status")).not.toHaveTextContent("The row was added.");
  });
});
