// HEL-2321 (design D7): a saved edit of a billed source drops what was read with the old settings, and reads nothing by itself.

import { act, fireEvent, screen } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import { fetchRestPreview, fetchSourceSample, refreshSource } from "../services/dataSourceService";
import { patchSourceConfig } from "../services/sourceConfigEditService";
import { fetchSourceSample as keepSample } from "../state/sourceSamplesSlice";
import { closed, confirm, openSettings, refusal, save, type } from "../test/editSettingsActions";
import { sample } from "../test/sampleFixtures";
import { bqQuery, described, references, snowflake } from "../test/warehouseFixtures";
import type { DataSource } from "../types/dataSource";
import { SourceDetailPanel } from "./SourceDetailPanel";

jest.mock("../services/sourceConfigEditService", () => ({ patchSourceConfig: jest.fn() }));
jest.mock("../services/dataSourceService", () => ({
  fetchSources: jest.fn().mockResolvedValue([]),
  fetchSourceReferences: jest.fn().mockResolvedValue([]),
  fetchCsvPreview: jest.fn(),
  fetchRestPreview: jest.fn(),
  fetchSourceSample: jest.fn(),
  refreshSource: jest.fn(),
  deleteSource: jest.fn(),
  updateSource: jest.fn(),
}));

const patchMock = jest.mocked(patchSourceConfig);
const sampleMock = jest.mocked(fetchSourceSample);
const previewMock = jest.mocked(fetchRestPreview);

function show(source: DataSource) {
  return renderWithStore(<SourceDetailPanel source={source} />, {
    sources: { references: references(source.id), referencesStatus: "succeeded" },
  });
}

beforeEach(() => {
  jest.clearAllMocks();
  patchMock.mockReset();
  sampleMock.mockReset();
});

describe.each([
  ["bigquery", bqQuery],
  ["snowflake", snowflake],
])("the pipeline editor's sample of a %s source", (_, source) => {
  async function editQuery() {
    openSettings();
    type("Query", "SELECT 3");
    save();
    confirm();
    await closed();
  }

  beforeEach(() => {
    patchMock.mockResolvedValue(source === bqQuery ? described(bqQuery) : { source });
    jest.mocked(refreshSource).mockResolvedValue(source);
  });

  it("is dropped by a saved edit, and reading it again waits for the user", async () => {
    const { store } = show(source);
    sampleMock.mockRejectedValueOnce(refusal("billed", { code: "SOURCE_READ_BILLED" }));
    sampleMock.mockResolvedValue(sample());
    await act(async () => {
      await store.dispatch(keepSample({ sourceId: source.id }));
      await store.dispatch(keepSample({ sourceId: source.id, force: true, load: true }));
    });
    expect(store.getState().sourceSamples.entries[source.id]?.sample).toBeDefined();
    await editQuery();
    expect(store.getState().sourceSamples.entries[source.id]).toBeUndefined();
    sampleMock.mockClear();
    await act(async () => {
      await store.dispatch(keepSample({ sourceId: source.id }));
    });
    expect(sampleMock).not.toHaveBeenCalled();
  });

  it("does not come back from an answer still on its way", async () => {
    const { store } = show(source);
    let answer: (v: ReturnType<typeof sample>) => void = () => {};
    sampleMock.mockReturnValue(new Promise((r) => (answer = r)));
    let reading: unknown;
    act(() => {
      reading = store.dispatch(keepSample({ sourceId: source.id, load: true }));
    });
    await editQuery();
    await act(async () => {
      answer(sample());
      await reading;
    });
    expect(store.getState().sourceSamples.entries[source.id]).toBeUndefined();
  });
});

describe("the Snowflake page's preview", () => {
  const column = () => screen.queryByRole("columnheader", { name: /old_column/ });

  it.each(["shown", "on its way"])("is dropped after an edit when %s", async (state) => {
    let answer: (v: { rows: Record<string, unknown>[] }) => void = () => {};
    previewMock.mockReturnValue(new Promise((r) => (answer = r)));
    patchMock.mockResolvedValue({ source: snowflake });
    show(snowflake);
    fireEvent.click(screen.getByRole("button", { name: "Preview" }));
    const arrive = () => act(async () => answer({ rows: [{ old_column: "1" }] }));
    if (state === "shown") await arrive();
    openSettings();
    type("Row cap", "5");
    save();
    await closed();
    if (state !== "shown") await arrive();
    expect(column()).not.toBeInTheDocument();
  });
});
