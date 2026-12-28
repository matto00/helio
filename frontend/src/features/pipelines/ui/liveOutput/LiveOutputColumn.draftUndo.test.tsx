// HEL-2272: a draft save that removed an Output also removed its run history, and the Undo restores the Output without it.
// The live column must not keep comparing with the deleted run it had cached for the page.
import { act, renderHook, screen } from "@testing-library/react";

import { renderWithStore } from "../../../../test/renderWithStore";
import { store } from "../../../../store/store";
import { makeHistory } from "../../../panels/history/historyFixtures";
import { resetHistoryCache } from "../../../panels/history/outputHistoryCache";
import * as historyService from "../../../panels/history/outputHistoryService";
import { undoPatchSet } from "../../../patchSets/services/patchSetService";
import { flushPromises } from "../../hooks/sessionEpochTestKit";
import { usePipelineDraftUndo } from "../../hooks/usePipelineDraftUndo";
import { getPipelineWithDefinition } from "../../services/draftSaveService";
import { getPipelineById } from "../../services/pipelineService";
import type { Output } from "../../types/output";
import { columnParts, makeOutput, PickHolder } from "./liveOutputTestHarness";

jest.mock("../../../panels/history/outputHistoryService", () =>
  require("../../test/LiveOutputColumnMockFactories").outputHistoryServiceMock(),
);
jest.mock("../../services/outputService", () =>
  require("../../test/LiveOutputColumnMockFactories").outputServiceMock(),
);
jest.mock("../../../patchSets/services/patchSetService");
jest.mock("../../services/draftSaveService");
jest.mock("../../services/pipelineService");
jest.mock("../../hooks/useLiveSampleState", () => ({
  useLiveSampleState: () => "ready",
}));

const fetchHistory = jest.mocked(historyService.fetchOutputHistory);

const lastRun = (rowCount: number) =>
  makeHistory({
    compare: null,
    current: { capturedAt: "2026-10-05T10:00:00Z", rowCount, value: 999 },
  });
const NO_RUN = makeHistory({ compare: null, current: null, sparkline: [], points: [] });

const restored = makeOutput({ id: "o1", name: "Restored" });
const untouched = makeOutput({ id: "o2", name: "Untouched", nodeStepId: "s2" });
const column = (outputs: Output[], step = "s1") => <PickHolder {...columnParts(outputs, step)} />;

async function undoDraftSave() {
  const undo = renderHook(() =>
    usePipelineDraftUndo({
      id: "p1",
      dispatch: store.dispatch,
      draft: {
        discard: jest.fn(),
        overlayRef: { current: undefined },
        staleRestoredRef: { current: false },
      } as never,
      pushToast: jest.fn() as never,
      mountedRef: { current: true },
      setNotice: jest.fn(),
      adoptDefinition: jest.fn(),
      resyncRef: { current: jest.fn() },
    }),
  );
  await act(async () => {
    undo.result.current.confirmUndoWithDraft("app-1");
    await flushPromises();
  });
}

/** The server's history: the restored Output's points go with the save that removed it; the other's stay. */
let removed = false;

beforeEach(() => {
  resetHistoryCache();
  removed = false;
  fetchHistory.mockReset();
  fetchHistory.mockImplementation((id) =>
    Promise.resolve(id === "o1" ? (removed ? NO_RUN : lastRun(4)) : lastRun(5)),
  );
  jest.mocked(undoPatchSet).mockResolvedValue(undefined as never);
  jest.mocked(getPipelineById).mockResolvedValue({ id: "p1" } as never);
  jest.mocked(getPipelineWithDefinition).mockResolvedValue({ id: "p1" } as never);
});

it("draws no last-run difference for an Output the Undo restored", async () => {
  const { rerender } = renderWithStore(column([restored]));
  expect(await screen.findByText("−2 vs last run")).toBeInTheDocument();

  removed = true;
  rerender(column([]));
  await undoDraftSave();
  rerender(column([restored]));
  await act(async () => {
    await flushPromises();
  });

  expect(screen.getByText("Rows out")).toBeInTheDocument();
  expect(screen.queryByText(/last run$/)).not.toBeInTheDocument();
});

it("keeps the baseline of an Output still on screen through the Undo", async () => {
  renderWithStore(column([untouched], "s2"));
  expect(await screen.findByText("−3 vs last run")).toBeInTheDocument();

  await undoDraftSave();

  expect(await screen.findByText("−3 vs last run")).toBeInTheDocument();
  expect(fetchHistory).toHaveBeenCalledTimes(2);
});
