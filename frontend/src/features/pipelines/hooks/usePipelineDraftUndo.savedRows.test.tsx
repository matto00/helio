// HEL-2272: the draft Undo calls the undo service directly, so it forgets the saved rows the live column had read; those
// rows are gone on the server.
import { act, renderHook } from "@testing-library/react";

import { store } from "../../../store/store";
import { undoPatchSet } from "../../patchSets/services/patchSetService";
import { getPipelineWithDefinition } from "../services/draftSaveService";
import { getOutputRows } from "../services/outputService";
import { getPipelineById } from "../services/pipelineService";
import { flushPromises } from "./sessionEpochTestKit";
import { usePipelineDraftUndo } from "./usePipelineDraftUndo";
import { clearSavedOutputRows, useSavedOutputRows } from "./useSavedOutputRows";

jest.mock("../../patchSets/services/patchSetService");
jest.mock("../services/draftSaveService");
jest.mock("../services/outputService");
jest.mock("../services/pipelineService");

const rowsMock = jest.mocked(getOutputRows);

beforeEach(() => {
  jest.resetAllMocks();
  clearSavedOutputRows();
  jest.mocked(getPipelineById).mockResolvedValue({ id: "pipe-A" } as never);
  jest.mocked(getPipelineWithDefinition).mockResolvedValue({ id: "pipe-A" } as never);
});

it("reads the saved rows again after an Undo, for a column still showing them", async () => {
  rowsMock.mockResolvedValueOnce({ items: [{ a: "old" }], total: 1, materialized: true } as never);
  const rows = renderHook(() => useSavedOutputRows("o1", true));
  await act(async () => {
    await flushPromises();
  });
  expect(rows.result.current).toMatchObject({ status: "ready", rows: [{ a: "old" }] });

  const undo = renderHook(() =>
    usePipelineDraftUndo({
      id: "pipe-A",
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
  jest.mocked(undoPatchSet).mockResolvedValue(undefined as never);
  rowsMock.mockResolvedValueOnce({ items: [], total: 0, materialized: false } as never);
  await act(async () => {
    undo.result.current.confirmUndoWithDraft("app-1");
    await flushPromises();
  });
  expect(rowsMock).toHaveBeenCalledTimes(2);
  expect(rows.result.current).toMatchObject({ status: "ready", rows: [] });
});
