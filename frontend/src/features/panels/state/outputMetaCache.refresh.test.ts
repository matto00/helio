import { httpClient } from "../../../services/httpClient";
import { makeOutput } from "../../../test/remountFixtures";
import { refreshHeldOutputs, resetOutputFreshness, retain } from "./outputFreshness";
import { fetchOutputMeta, getOutputMetaCached, peekOutputMeta } from "./outputMetaCache";

// HEL-2043 (skeptic-final-2 CR1): an apply or an Undo leaves nothing held to be served, or captured into a warm copy.
jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn(), patch: jest.fn(), delete: jest.fn() },
}));
const http = jest.mocked(httpClient);

beforeEach(() => {
  jest.clearAllMocks();
  resetOutputFreshness();
});

it("refreshHeldOutputs drops a held Output, so it is neither served nor peeked, and the next read asks again", async () => {
  http.get.mockResolvedValueOnce({ data: makeOutput("o1", "chart", { annotation: "Old" }) });
  await fetchOutputMeta("o1");
  retain("o1");
  expect(getOutputMetaCached("o1")).toBeDefined();
  refreshHeldOutputs();
  expect(getOutputMetaCached("o1")).toBeUndefined();
  expect(peekOutputMeta("o1")).toBeUndefined();
  http.get.mockResolvedValueOnce({ data: makeOutput("o1", "chart", { annotation: "New" }) });
  const next = await fetchOutputMeta("o1");
  expect((next.config as { annotation?: string }).annotation).toBe("New");
  expect(http.get).toHaveBeenCalledTimes(2);
});
