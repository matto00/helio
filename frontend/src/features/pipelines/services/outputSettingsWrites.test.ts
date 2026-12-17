// HEL-2172 design D4: every client service function that writes an Output's name or configuration records the save in the
// same-tab registry, on success, INSIDE the service function (so no hook unmount or `mountedRef` guard can skip it), and the
// Output route writes the returned Output through to the metadata cache.
//  1. `updateOutput` (thunks and `tableRendererPersistence.ts`)   2. `saveDraft` (the pipeline draft save)
//  3. `applyPatchSet` / `undoPatchSet` (also called directly by the draft Undo)
//  4. a patch-set outcome (`refreshListsForEdits`, "all"); the dashboard and pipeline proposal applies only CREATE.
import { httpClient } from "../../../services/httpClient";
import { applyPatchSet, undoPatchSet } from "../../patchSets/services/patchSetService";
import { refreshListsForEdits } from "../../patchSets/state/refreshListsForEdits";
import { localSettingsAt, resetLocalOutputSettings } from "../../panels/state/localOutputSettings";
import { resetOutputFreshness, retain } from "../../panels/state/outputFreshness";
import { getOutputMetaCached } from "../../panels/state/outputMetaCache";
import type { Output } from "../types/output";
import { saveDraft } from "./draftSaveService";
import { updateOutput } from "./outputService";

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn(), patch: jest.fn(), delete: jest.fn() },
}));
jest.mock("../state/pipelinesThunks", () => ({
  ...jest.requireActual("../state/pipelinesThunks"),
  refreshPipelineList: () => ({ type: "t/refreshPipelineList" }),
  fetchPipelineById: () => ({ type: "t/byId" }),
  fetchPipelineSteps: () => ({ type: "t/steps" }),
}));
jest.mock("../../sources/state/sourcesSlice", () => ({
  ...jest.requireActual("../../sources/state/sourcesSlice"),
  fetchSources: () => ({ type: "t/src" }),
}));

const http = jest.mocked(httpClient);
const iso = (ms: number) => new Date(ms).toISOString();
const output = (id: string, savedAt: number, annotation = `at ${savedAt}`): Output => ({
  id,
  pipelineId: "pl",
  ownerId: "me",
  name: id,
  kind: "chart",
  config: { annotation },
  schema: [],
  createdAt: iso(1),
  updatedAt: iso(savedAt),
});

let nowSpy: jest.SpyInstance<number, []>;
beforeEach(() => {
  jest.clearAllMocks();
  resetOutputFreshness();
  resetLocalOutputSettings();
  nowSpy = jest.spyOn(Date, "now").mockReturnValue(90_000);
});
afterEach(() => nowSpy.mockRestore());

describe("D4.1 updateOutput", () => {
  it("records the response's own updatedAt and writes the returned Output through to the metadata cache", async () => {
    http.patch.mockResolvedValue({ data: output("o1", 8_000, "New note") });
    await updateOutput("o1", { config: { annotation: "New note" } });
    expect(localSettingsAt("o1")).toBe(8_000);
    retain("o1");
    expect(getOutputMetaCached("o1")?.config).toEqual({ annotation: "New note" });
  });

  it("records nothing when the save fails", async () => {
    http.patch.mockRejectedValue(new Error("403"));
    await expect(updateOutput("o1", { name: "x" })).rejects.toThrow("403");
    expect(localSettingsAt("o1")).toBeNull();
  });

  it("never lets an older response lower a newer recorded time", async () => {
    http.patch.mockResolvedValueOnce({ data: output("o1", 9_000) });
    await updateOutput("o1", { name: "a" });
    http.patch.mockResolvedValueOnce({ data: output("o1", 7_000) });
    await updateOutput("o1", { name: "b" });
    expect(localSettingsAt("o1")).toBe(9_000);
  });
});

describe("D4.2 saveDraft (the pipeline draft save)", () => {
  it("records every Output of the saved definition from the response, with no need for any hook to be mounted", async () => {
    http.post.mockResolvedValue({
      data: {
        saved: {
          fingerprint: "f",
          applicationId: "app",
          definition: { steps: [], roots: [], outputs: [output("o1", 8_000), output("o2", 8_500)] },
        },
        run: null,
      },
    });
    await saveDraft("pl", { baseFingerprint: "f0", steps: [], outputs: [] });
    expect(localSettingsAt("o1")).toBe(8_000);
    expect(localSettingsAt("o2")).toBe(8_500);
    expect(localSettingsAt("never-registered")).toBeNull();
    retain("o1");
    expect(getOutputMetaCached("o1")?.updatedAt).toBe(iso(8_000));
  });
});

describe("D4.3 applyPatchSet / undoPatchSet (also called directly by the draft Undo)", () => {
  const patchSet = (kind: string) => ({
    edits: [{ target: { kind, id: "o1" }, op: "update" as const, patch: { config: {} } }],
  });

  it("an apply that names an edited Output with its updatedAt records that Output only", async () => {
    http.post.mockResolvedValue({
      data: {
        edits: [{ index: 0, status: "applied", resultingState: output("o1", 8_000) }],
        applicationId: "app",
      },
    });
    await applyPatchSet(patchSet("output") as never);
    expect(localSettingsAt("o1")).toBe(8_000);
    expect(localSettingsAt("o2")).toBeNull();
  });

  it("an apply of an Output edit whose outcome carries no updatedAt falls back to the floor, sampled AFTER the response", async () => {
    http.post.mockImplementation(async () => {
      nowSpy.mockReturnValue(95_000);
      return { data: { edits: [{ index: 0, status: "applied" }], applicationId: "app" } };
    });
    await applyPatchSet(patchSet("output") as never);
    expect(localSettingsAt("o1")).toBe(95_000);
    expect(localSettingsAt("any-other")).toBe(95_000);
  });

  it("an apply that edits no Output records nothing", async () => {
    http.post.mockResolvedValue({
      data: {
        edits: [{ index: 0, status: "applied", resultingState: { id: "d1" } }],
        applicationId: "a",
      },
    });
    await applyPatchSet(patchSet("dashboard") as never);
    expect(localSettingsAt("o1")).toBeNull();
  });

  it("an undo that restores an Output records its restored updatedAt", async () => {
    http.post.mockResolvedValue({
      data: { edits: [{ index: 0, status: "restored", resultingState: output("o1", 9_100) }] },
    });
    await undoPatchSet("app");
    expect(localSettingsAt("o1")).toBe(9_100);
  });

  it("an undo outcome that restored something without saying what falls back to the floor", async () => {
    http.post.mockImplementation(async () => {
      nowSpy.mockReturnValue(96_000);
      return { data: { edits: [{ index: 0, status: "restored", resultingState: null }] } };
    });
    await undoPatchSet("app");
    expect(localSettingsAt("o1")).toBe(96_000);
  });
});

describe("D4.4 a patch-set outcome reaching refreshListsForEdits", () => {
  it('"all" (an in-conversation apply that does not hold its edits) sets the floor', () => {
    nowSpy.mockReturnValue(97_000);
    const dispatch = jest.fn();
    refreshListsForEdits(
      "all",
      dispatch as never,
      (() => ({
        outputs: { allStatus: "idle" },
        pipelines: { currentPipeline: null },
      })) as never,
    );
    expect(localSettingsAt("o1")).toBe(97_000);
  });

  it("edits that touch no Output, pipeline or data source leave the Output registry alone", () => {
    const dispatch = jest.fn();
    refreshListsForEdits(
      [{ target: { kind: "dashboard" }, op: "update" }],
      dispatch as never,
      (() => ({
        outputs: { allStatus: "idle" },
        pipelines: { currentPipeline: null },
      })) as never,
    );
    expect(localSettingsAt("o1")).toBeNull();
  });
});
