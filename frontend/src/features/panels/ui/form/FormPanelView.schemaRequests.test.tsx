// HEL-2113 — a form panel asks for its schema once per mount lifetime: React.StrictMode's simulated unmount and
// remount (dev build only) joins the in-flight request instead of starting a second one.
//
// The StrictMode count tests are the red-first proof (two requests per form before the fix). The lifetime case and the
// "Retry after a rejection" case PASS on the code before the fix too: they guard the dedupe's boundaries (an entry
// never outlives its subscribers; a failure is never reused) and are backed by mutations, not by a red run.
//
// StrictMode comes from RTL's `reactStrictMode` config (outermost, around the harness's providers): a StrictMode
// element nested inside `renderWithStore`'s providers does not double-invoke effects in this harness (probed).

import { act, configure, fireEvent, screen } from "@testing-library/react";
import { FormPanelView } from "./FormPanelView";
import { fetchDatasetSchema as fetchDatasetSchemaRequest } from "../../../sources/services/dataSourceService";
import { fetchFormSchema as fetchFormSchemaRequest } from "../../services/panelService";
import { renderWithStore, config, schemaFields } from "../../test/FormPanelViewHelpers";
import type { FormPanelConfig } from "../../types/panel";

jest.mock("../../../sources/services/dataSourceService", () => ({
  fetchDatasetSchema: jest.fn(),
  fetchFieldAggregate: jest.fn(),
}));

jest.mock("../../services/panelService", () => ({
  fetchFormSchema: jest.fn(),
  submitFormPanel: jest.fn(),
  parseFieldErrors: jest.requireActual("../../services/panelService").parseFieldErrors,
}));

jest.mock("../../../pipelines/services/pipelineService", () => ({
  ...jest.requireActual("../../../pipelines/services/pipelineService"),
  runPipeline: jest.fn(),
}));

const fetchDatasetSchemaMock = jest.mocked(fetchDatasetSchemaRequest);
const fetchFormSchemaMock = jest.mocked(fetchFormSchemaRequest);

const secondConfig: FormPanelConfig = { ...config, dataSourceId: "ds-2" };

function twoForms(formOwnerId: string) {
  return (
    <>
      <FormPanelView formOwnerId={formOwnerId} title="One" panelId="panel-1" config={config} />
      <FormPanelView
        formOwnerId={formOwnerId}
        title="Two"
        panelId="panel-2"
        config={secondConfig}
      />
    </>
  );
}

async function flushMicrotasks() {
  await act(async () => {
    await Promise.resolve();
    await Promise.resolve();
  });
}

describe("FormPanelView schema requests (HEL-2113)", () => {
  beforeAll(() => configure({ reactStrictMode: true }));
  afterAll(() => configure({ reactStrictMode: false }));

  beforeEach(() => {
    fetchDatasetSchemaMock.mockReset();
    fetchFormSchemaMock.mockReset();
  });

  it("owner under StrictMode: one dataset schema request per form, no form-schema request", async () => {
    fetchDatasetSchemaMock.mockResolvedValue({ fields: schemaFields });
    renderWithStore(twoForms("user-1"));
    await screen.findByRole("form", { name: "One" });
    await screen.findByRole("form", { name: "Two" });

    expect(fetchDatasetSchemaMock.mock.calls.map(([id]) => id).sort()).toEqual(["ds-1", "ds-2"]);
    expect(fetchFormSchemaMock).not.toHaveBeenCalled();
  });

  it("non-owner under StrictMode: one form-schema request per panel, no dataset request", async () => {
    fetchFormSchemaMock.mockResolvedValue({ fields: schemaFields });
    renderWithStore(twoForms("someone-else"));
    await screen.findByRole("form", { name: "One" });
    await screen.findByRole("form", { name: "Two" });

    expect(fetchFormSchemaMock.mock.calls.map(([id]) => id).sort()).toEqual(["panel-1", "panel-2"]);
    expect(fetchDatasetSchemaMock).not.toHaveBeenCalled();
  });

  it("guard: an entry does not outlive its subscribers, so a later mount starts a new request", async () => {
    configure({ reactStrictMode: false });
    try {
      fetchDatasetSchemaMock.mockReturnValue(new Promise(() => {}));
      const first = renderWithStore(
        <FormPanelView formOwnerId="user-1" title="One" panelId="panel-1" config={config} />,
      );
      expect(fetchDatasetSchemaMock).toHaveBeenCalledTimes(1);

      first.unmount();
      await flushMicrotasks();

      renderWithStore(
        <FormPanelView formOwnerId="user-1" title="One" panelId="panel-1" config={config} />,
      );
      expect(fetchDatasetSchemaMock).toHaveBeenCalledTimes(2);
    } finally {
      configure({ reactStrictMode: true });
    }
  });

  it("guard: Retry after a rejected request issues a new request", async () => {
    fetchDatasetSchemaMock.mockRejectedValue(new Error("boom"));
    renderWithStore(
      <FormPanelView formOwnerId="user-1" title="One" panelId="panel-1" config={config} />,
    );
    await screen.findByRole("alert");

    // StrictMode makes the pre-fix count 2 here, so count only what Retry adds.
    const before = fetchDatasetSchemaMock.mock.calls.length;
    fetchDatasetSchemaMock.mockResolvedValue({ fields: schemaFields });
    fireEvent.click(screen.getByRole("button", { name: /retry/i }));
    await screen.findByRole("form", { name: "One" });
    expect(fetchDatasetSchemaMock).toHaveBeenCalledTimes(before + 1);
  });
});
