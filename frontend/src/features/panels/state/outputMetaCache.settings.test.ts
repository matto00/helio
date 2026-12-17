// HEL-2172 design D3: the metadata cache itself respects an Output's `settingsUpdatedAt`.
//  (a) a change-signals response evicts every held entry saved before the signal's settings time; the eviction takes effect on the
//      NEXT read and never makes a mounted card refetch;
//  (b) a seed never overwrites a held entry that is equal or newer.
import { fetchPublicOutputMeta } from "../../dashboards/services/publicDashboardService";
import { getOutputById } from "../../pipelines/services/outputService";
import type { Output } from "../../pipelines/types/output";
import { resetOutputFreshness, retain, subscribeOutputRefresh } from "./outputFreshness";
import {
  evictOutputsSettingsNewerThan,
  fetchOutputMeta,
  getOutputMetaCached,
  scopeOutputToPanel,
  seedOutputMeta,
} from "./outputMetaCache";

jest.mock("../../dashboards/services/publicDashboardService");
jest.mock("../../pipelines/services/outputService");

const iso = (ms: number) => new Date(ms).toISOString();
const owner = (id: string, savedAt: number): Output => ({
  id,
  pipelineId: "pl",
  ownerId: "me",
  name: id,
  kind: "chart",
  config: { annotation: `saved at ${savedAt}` },
  schema: [],
  createdAt: iso(1),
  updatedAt: iso(savedAt),
});
const signalFor = (outputId: string, settingsAt: number) => [
  { outputId, dataUpdatedAt: null, settingsUpdatedAt: iso(settingsAt) },
];

let nowSpy: jest.SpyInstance<number, []>;
beforeEach(() => {
  jest.resetAllMocks();
  resetOutputFreshness();
  nowSpy = jest.spyOn(Date, "now").mockReturnValue(50_000);
});
afterEach(() => nowSpy.mockRestore());

describe("D3a: signals evict a held entry older than the Output's settings time", () => {
  it("evicts an owner entry whose own updatedAt is older, and the next read asks the server", async () => {
    jest.mocked(getOutputById).mockResolvedValueOnce(owner("o1", 5_000));
    await fetchOutputMeta("o1");
    retain("o1");
    expect(getOutputMetaCached("o1")?.updatedAt).toBe(iso(5_000));

    evictOutputsSettingsNewerThan(signalFor("o1", 7_000));
    expect(getOutputMetaCached("o1")).toBeUndefined();

    jest.mocked(getOutputById).mockResolvedValueOnce(owner("o1", 7_000));
    expect((await fetchOutputMeta("o1")).updatedAt).toBe(iso(7_000));
    expect(getOutputById).toHaveBeenCalledTimes(2);
  });

  it("keeps an entry saved at the same instant or later, and an Output the signals do not name", async () => {
    jest.mocked(getOutputById).mockResolvedValue(owner("o1", 5_000));
    await fetchOutputMeta("o1");
    retain("o1");
    evictOutputsSettingsNewerThan(signalFor("o1", 5_000));
    evictOutputsSettingsNewerThan(signalFor("o2", 9_000));
    evictOutputsSettingsNewerThan([{ outputId: "o1", dataUpdatedAt: null }]);
    expect(getOutputMetaCached("o1")?.id).toBe("o1");
  });

  it("does not make a mounted card refetch: eviction acts on the next read only (no output-refresh broadcast)", async () => {
    jest.mocked(getOutputById).mockResolvedValue(owner("o1", 5_000));
    await fetchOutputMeta("o1");
    const refresh = jest.fn();
    subscribeOutputRefresh(refresh);
    evictOutputsSettingsNewerThan(signalFor("o1", 7_000));
    expect(refresh).not.toHaveBeenCalled();
    expect(getOutputById).toHaveBeenCalledTimes(1);
  });

  it("a per-panel (scoped) entry has no updatedAt: it is compared with the instant its read STARTED", async () => {
    scopeOutputToPanel("o1", "dash", "panel");
    let finish: (m: never) => void = () => undefined;
    jest.mocked(fetchPublicOutputMeta).mockReturnValue(
      new Promise((resolve) => {
        finish = resolve as (m: never) => void;
      }),
    );
    nowSpy.mockReturnValue(5_000); // the read starts, then the Output is saved at 6000 ...
    const read = fetchOutputMeta("o1");
    nowSpy.mockReturnValue(9_000); // ... and the read finishes after the save, with the OLD row
    finish({ kind: "chart", config: { annotation: "old" }, schema: [] } as never);
    await read;
    retain("o1");
    expect(getOutputMetaCached("o1")).toBeDefined();
    evictOutputsSettingsNewerThan(signalFor("o1", 6_000));
    expect(getOutputMetaCached("o1")).toBeUndefined();
  });

  it("a scoped read that started after the save is kept", async () => {
    scopeOutputToPanel("o1", "dash", "panel");
    jest
      .mocked(fetchPublicOutputMeta)
      .mockResolvedValue({ kind: "chart", config: {}, schema: [] } as never);
    nowSpy.mockReturnValue(8_000);
    await fetchOutputMeta("o1");
    retain("o1");
    evictOutputsSettingsNewerThan(signalFor("o1", 6_000));
    expect(getOutputMetaCached("o1")).toBeDefined();
  });
});

describe("D3b: a seed never overwrites a held entry that is equal or newer", () => {
  it("keeps the held, newer metadata when an older stored copy is seeded", async () => {
    jest.mocked(getOutputById).mockResolvedValue(owner("o1", 9_000));
    await fetchOutputMeta("o1");
    retain("o1");
    seedOutputMeta("o1", owner("o1", 5_000));
    expect(getOutputMetaCached("o1")?.updatedAt).toBe(iso(9_000));
  });

  it("keeps the held entry on an equal time, and replaces an older one", async () => {
    jest.mocked(getOutputById).mockResolvedValue(owner("o1", 5_000));
    await fetchOutputMeta("o1");
    retain("o1");
    const equal = owner("o1", 5_000);
    seedOutputMeta("o1", equal);
    expect(getOutputMetaCached("o1")).not.toBe(equal);
    seedOutputMeta("o1", owner("o1", 6_000));
    expect(getOutputMetaCached("o1")?.updatedAt).toBe(iso(6_000));
  });
});
