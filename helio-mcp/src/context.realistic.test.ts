/**
 * `buildWorkspaceContext` against the 25-source/43-pipeline realistic fixture (HEL-865).
 *
 * Split from `context.test.ts` (HEL-1945); the describe titles and test names are unchanged.
 */

import { buildWorkspaceContext, DEFAULT_BUDGET_BYTES, type WorkspaceContext } from "./context.js";
import {
  BIG_BUDGET,
  REALISTIC_COLS_PER_SOURCE,
  REALISTIC_PIPELINES,
  REALISTIC_SOURCES,
  REALISTIC_STEP_WIDTHS,
  buildRealisticFixture,
  realisticFakeApi,
} from "./testing/realisticFixture.js";

describe("buildWorkspaceContext — 25-source/43-pipeline realistic fixture (HEL-865)", () => {
  it("full mode exceeds DEFAULT_BUDGET_BYTES on the realistic fixture (the red arm HEL-907's thinner fixture could never fire)", async () => {
    // HEL-1765: the intent -- the full response of this workspace is over the budget -- now reads as: unbounded it is over
    // it, and the default response is paged (it does not hold the whole workspace) rather than merely reporting the excess.
    const unbounded = await buildWorkspaceContext(
      realisticFakeApi(buildRealisticFixture()),
      BIG_BUDGET,
    );
    expect(unbounded.counts).toEqual({
      dataSources: REALISTIC_SOURCES,
      pipelines: REALISTIC_PIPELINES,
      dashboards: 0,
    });
    expect(unbounded.pipelines).toHaveLength(REALISTIC_PIPELINES);
    expect(unbounded.truncation.estimatedSizeBytes).toBeGreaterThan(DEFAULT_BUDGET_BYTES);

    const paged = await buildWorkspaceContext(realisticFakeApi(buildRealisticFixture()));
    expect(paged.truncation.estimatedSizeBytes).toBeLessThanOrEqual(DEFAULT_BUDGET_BYTES);
    expect(paged.truncation.page.next).toBeDefined();
    expect(paged.dataSources.length + paged.pipelines.length).toBeLessThan(
      REALISTIC_SOURCES + REALISTIC_PIPELINES,
    );
  });

  it("concise mode is smaller than full on the SAME fixture and fits more per page -- both directions proven on one fixture (task 6.3)", async () => {
    const fixture = buildRealisticFixture();
    const full = await buildWorkspaceContext(realisticFakeApi(fixture), BIG_BUDGET);
    const concise = await buildWorkspaceContext(realisticFakeApi(fixture), BIG_BUDGET, true);

    expect(full.truncation.estimatedSizeBytes).toBeGreaterThan(DEFAULT_BUDGET_BYTES);
    expect(concise.truncation.estimatedSizeBytes).toBeLessThan(full.truncation.estimatedSizeBytes);
    // design.md D8: record the measured headroom so future work can see it, not just assert < full.
    expect(concise.truncation.estimatedSizeBytes).toBeGreaterThan(150_000);
    // the default pages: both under the budget, concise holding more pipelines than full
    const fullPage = await buildWorkspaceContext(realisticFakeApi(fixture));
    const concisePage = await buildWorkspaceContext(realisticFakeApi(fixture), undefined, true);
    expect(fullPage.truncation.estimatedSizeBytes).toBeLessThanOrEqual(DEFAULT_BUDGET_BYTES);
    expect(concisePage.truncation.estimatedSizeBytes).toBeLessThanOrEqual(DEFAULT_BUDGET_BYTES);
    expect(concisePage.pipelines.length).toBeGreaterThan(fullPage.pipelines.length);
  });

  it("concise mode retains every source and every pipeline -- omits depth, never breadth (task 6.4)", async () => {
    // HEL-1765: "never breadth" now means every entity is obtainable by following the next offsets, exactly once.
    const api = realisticFakeApi(buildRealisticFixture());
    const sourceIds: string[] = [];
    const pipelineIds: string[] = [];
    let offsets: { dataSourceOffset?: number; pipelineOffset?: number } = {};
    for (let i = 0; i < 100; i++) {
      const page = await buildWorkspaceContext(api, undefined, true, offsets);
      sourceIds.push(...page.dataSources.map((s) => s.id));
      pipelineIds.push(...page.pipelines.map((p) => p.id));
      if (!page.truncation.page.next) break;
      offsets = page.truncation.page.next;
    }
    expect(sourceIds).toHaveLength(REALISTIC_SOURCES);
    expect(pipelineIds).toHaveLength(REALISTIC_PIPELINES);
    expect(new Set(sourceIds).size).toBe(REALISTIC_SOURCES);
    expect(new Set(pipelineIds).size).toBe(REALISTIC_PIPELINES);
  });

  it("a step whose full entry lists N columns carries a count of N and no column list in concise mode (task 6.5)", async () => {
    const fixture = buildRealisticFixture();
    const full = await buildWorkspaceContext(realisticFakeApi(fixture), BIG_BUDGET);
    const concise = await buildWorkspaceContext(realisticFakeApi(fixture), BIG_BUDGET, true);

    const fullFirstStep = full.pipelines[0]!.steps[0]!;
    const conciseFirstStep = concise.pipelines[0]!.steps[0]!;
    expect(fullFirstStep.outputColumns).toHaveLength(REALISTIC_STEP_WIDTHS[0]!);
    expect(conciseFirstStep.outputColumnCount).toBe(REALISTIC_STEP_WIDTHS[0]!);
    expect(conciseFirstStep).not.toHaveProperty("outputColumns");
  });

  it("every Output's schema survives concise mode intact (task 6.5)", async () => {
    const fixture = buildRealisticFixture();
    const full = await buildWorkspaceContext(realisticFakeApi(fixture), BIG_BUDGET);
    const concise = await buildWorkspaceContext(realisticFakeApi(fixture), BIG_BUDGET, true);

    for (let i = 0; i < full.pipelines.length; i++) {
      expect(concise.pipelines[i]!.outputs).toEqual(full.pipelines[i]!.outputs);
    }
  });

  it("also omits per-source inferredSchema by field count in concise mode", async () => {
    const fixture = buildRealisticFixture();
    const full = await buildWorkspaceContext(realisticFakeApi(fixture), BIG_BUDGET);
    const concise = await buildWorkspaceContext(realisticFakeApi(fixture), BIG_BUDGET, true);

    expect(full.dataSources[0]!.inferredSchema).toHaveLength(REALISTIC_COLS_PER_SOURCE);
    expect(concise.dataSources[0]!.inferredSchemaFieldCount).toBe(REALISTIC_COLS_PER_SOURCE);
    expect(concise.dataSources[0]).not.toHaveProperty("inferredSchema");
  });

  it("truncation.applied is true with a populated omission enumeration in concise mode, false with an empty one in full mode (task 6.7)", async () => {
    const fixture = buildRealisticFixture();
    const full = await buildWorkspaceContext(realisticFakeApi(fixture), BIG_BUDGET);
    const concise = await buildWorkspaceContext(realisticFakeApi(fixture), BIG_BUDGET, true);

    expect(full.truncation.applied).toBe(false);
    expect(full.truncation.omittedDetailKinds).toEqual([]);
    expect(concise.truncation.applied).toBe(true);
    expect(concise.truncation.omittedDetailKinds.length).toBeGreaterThan(0);
  });

  it("the default response (concise absent) is byte-identical to the explicit full-mode response (task 6.6)", async () => {
    const fixture = buildRealisticFixture();
    const withDefaultArgs = await buildWorkspaceContext(realisticFakeApi(fixture), BIG_BUDGET);
    const withExplicitFalse = await buildWorkspaceContext(
      realisticFakeApi(buildRealisticFixture()),
      BIG_BUDGET,
      false,
    );

    // generatedAt is a live timestamp -- the only field this call is expected to vary; every other
    // field, including every array's length and every nested key, must match exactly.
    const strip = (c: WorkspaceContext) => ({ ...c, generatedAt: "" });
    expect(strip(withDefaultArgs)).toEqual(strip(withExplicitFalse));
    expect(withDefaultArgs.dataSources[0]).not.toHaveProperty("inferredSchemaFieldCount");
    expect(withDefaultArgs.pipelines[0]!.steps[0]).not.toHaveProperty("outputColumnCount");
  });
});
