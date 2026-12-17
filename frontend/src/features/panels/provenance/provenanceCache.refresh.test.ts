import {
  getCachedProvenance,
  loadProvenance,
  outputProvenanceKey,
  resetProvenanceCache,
  subscribeProvenanceInvalidation,
} from "./provenanceCache";
import { refreshHeldOutputs } from "../state/outputFreshness";
import type { Provenance } from "./provenanceService";

// HEL-2043 (skeptic-final-2 CR1 matrix): an apply or an Undo may rename a pipeline or a source, so a held provenance chain is dropped.
const chain = (name: string) => ({ pipeline: { name }, sources: [] }) as unknown as Provenance;

describe("provenanceCache after refreshHeldOutputs", () => {
  beforeEach(() => resetProvenanceCache());

  it("drops every held chain, so the next read fetches again", async () => {
    const key = outputProvenanceKey("o1");
    await loadProvenance(key, () => Promise.resolve(chain("Old")));
    expect(getCachedProvenance(key)?.pipeline.name).toBe("Old");
    refreshHeldOutputs();
    expect(getCachedProvenance(key)).toBeUndefined();
    const fetcher = jest.fn(() => Promise.resolve(chain("New")));
    await loadProvenance(key, fetcher);
    expect(fetcher).toHaveBeenCalledTimes(1);
    expect(getCachedProvenance(key)?.pipeline.name).toBe("New");
  });

  it("a load already in flight cannot put its older chain back", async () => {
    const key = outputProvenanceKey("o2");
    let release: (p: Provenance) => void = () => undefined;
    const pending = loadProvenance(key, () => new Promise<Provenance>((r) => (release = r)));
    refreshHeldOutputs();
    release(chain("Stale"));
    await pending;
    expect(getCachedProvenance(key)).toBeUndefined();
  });

  it("tells the Invalid-data badges to read again", () => {
    const seen = jest.fn();
    const off = subscribeProvenanceInvalidation(seen);
    refreshHeldOutputs();
    off();
    expect(seen).toHaveBeenCalledTimes(1);
  });
});
