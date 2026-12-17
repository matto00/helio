import { act, renderHook } from "@testing-library/react";

import { refreshHeldOutputs } from "../../panels/state/outputFreshness";
import { getOutputRows } from "../services/outputService";
import { clearSavedOutputRows, useSavedOutputRows } from "./useSavedOutputRows";

// HEL-2043 (cycle 9): the saved rows the pipeline page's live column falls back to are read once per Output per page load. An apply
// that changed the Output (its columns follow its config) drops them, and a column still showing them reads again.
jest.mock("../services/outputService");
const rowsMock = jest.mocked(getOutputRows);
const page = (v: string) => ({ items: [{ a: v }], columns: ["a"], total: 1 }) as never;

beforeEach(() => {
  clearSavedOutputRows();
  rowsMock.mockReset();
});

it("reads the saved rows again after an apply, for a column still showing them", async () => {
  rowsMock.mockResolvedValueOnce(page("old"));
  const { result } = renderHook(() => useSavedOutputRows("o1", true));
  await act(async () => {
    await Promise.resolve();
    await Promise.resolve();
  });
  expect(result.current).toMatchObject({ status: "ready", rows: [{ a: "old" }] });
  rowsMock.mockResolvedValueOnce(page("new"));
  await act(async () => {
    refreshHeldOutputs();
    await Promise.resolve();
    await Promise.resolve();
  });
  expect(rowsMock).toHaveBeenCalledTimes(2);
  expect(result.current).toMatchObject({ status: "ready", rows: [{ a: "new" }] });
});
