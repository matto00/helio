// HEL-1085/HEL-1087 — loading skeleton, InlineError + Retry (re-fetches), authored field order,
// and the submit path: success, client-side block, server field errors, transport failure,
// preserved input on rejection, and computed-ARIA-only assertions (C1).

import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { FormPanelView } from "./FormPanelView";
import {
  fetchDatasetSchema as fetchDatasetSchemaRequest,
  fetchFieldAggregate as fetchFieldAggregateRequest,
} from "../../../sources/services/dataSourceService";
import { submitFormPanel as submitFormPanelRequest } from "../../services/panelService";
import { runPipeline as runPipelineRequest } from "../../../pipelines/services/pipelineService";
import type { Toast, ToastListItem } from "../../../toasts/state/toastsSlice";
import { ToastViewport } from "../../../../shared/ui/Toast";
import type { FormPanelConfig } from "../../types/panel";
import {
  renderWithStore,
  config,
  schemaFields,
  axiosErrorWith,
} from "../../test/FormPanelViewHelpers";

jest.mock("../../../sources/services/dataSourceService", () => ({
  fetchDatasetSchema: jest.fn(),
  fetchFieldAggregate: jest.fn(),
}));

jest.mock("../../services/panelService", () => ({
  submitFormPanel: jest.fn(),
  parseFieldErrors: jest.requireActual("../../services/panelService").parseFieldErrors,
}));

jest.mock("../../../pipelines/services/pipelineService", () => ({
  ...jest.requireActual("../../../pipelines/services/pipelineService"),
  runPipeline: jest.fn(),
}));

const fetchDatasetSchemaMock = jest.mocked(fetchDatasetSchemaRequest);

const fetchFieldAggregateMock = jest.mocked(fetchFieldAggregateRequest);

const submitFormPanelMock = jest.mocked(submitFormPanelRequest);

const runPipelineMock = jest.mocked(runPipelineRequest);

// HEL-1088 design.md Decision 1/2/3 — the compact single-counter-field layout: every `+`/`-`
// submits immediately as a delta, the local value is an optimistic tally that accumulates across
// clicks and reverts on rejection, and a rejected/failed increment must write nothing.
describe("FormPanelView — compact single-counter-field layout", () => {
  const counterConfig: FormPanelConfig = {
    dataSourceId: "ds-2",
    fields: [{ sourceField: "delta", control: "counter", label: "Widgets", step: 5 }],
    submit: { writeMode: "append", resetOnSuccess: false },
  };

  const counterSchemaFields = [
    { name: "delta", type: "integer" as const, required: false },
    { name: "occurred_at", type: "timestamp" as const, required: false },
    { name: "value", type: "integer" as const, required: false },
  ];

  beforeEach(() => {
    fetchDatasetSchemaMock.mockReset();
    submitFormPanelMock.mockReset();
    fetchFieldAggregateMock.mockReset();
  });

  async function renderCompact() {
    fetchDatasetSchemaMock.mockResolvedValueOnce({ fields: counterSchemaFields });
    renderWithStore(
      <FormPanelView
        formOwnerId="user-1"
        title="Widgets"
        panelId="panel-2"
        config={counterConfig}
      />,
    );
    return screen.findByRole("spinbutton", { name: "Widgets" });
  }

  // 3.7 (failing-first before the unconditional reconcileGeneration bump): click A settles
  // (success, dispatches fetch F1), then B and C fire; B settles (success, map still has C --
  // no new dispatch); C settles (a definite rejection, empties the map). This exact ordering is
  // forced (never a same-order mock) -- F1's result must be discarded as stale, and the displayed
  // value must reflect B's own committed contribution plus C's own rollback.
  // HEL-1169: updated per design.md D2 -- C's own settle (whatever kind) now ALSO
  // unconditionally dispatches its own reconciliation fetch (F2) once it empties the map, unlike
  // pre-HEL-1169 behavior where a rejection never reconciled at all. C is kept a DEFINITE
  // rejection here (not response-less) so this test's own rollback assertion stays exactly what
  // it always tested -- the response-less/indeterminate case is covered separately by 1.1 and
  // 2.6.
  it("3.7: a stale fetch is discarded even when invalidated by a sibling's success that didn't itself empty the map, followed by a rejection that did (which now dispatches its own fetch too)", async () => {
    // Click A: resolves immediately (its own settle dispatches F1, captured below).
    submitFormPanelMock.mockResolvedValueOnce({
      rows: [{ id: "a", seq: 0, updatedAt: "now" }],
      updatedAt: "now",
      deniedPipelines: [],
    });
    let resolveF1!: (v: { field: string; op: string; value: number }) => void;
    fetchFieldAggregateMock.mockReturnValueOnce(
      new Promise((resolve) => {
        resolveF1 = resolve;
      }),
    );
    const control = await renderCompact();
    const increaseButton = screen.getByRole("button", { name: /increase widgets/i });

    fireEvent.click(increaseButton); // A
    await waitFor(() => expect(fetchFieldAggregateMock).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(control).toHaveAttribute("aria-valuenow", "5")); // A's own delta

    // B and C fire while F1 is still outstanding -- both held open until explicitly resolved.
    let resolveB!: (v: {
      rows: { id: string; seq: number; updatedAt: string }[];
      updatedAt: string;
      deniedPipelines: never[];
    }) => void;
    let rejectC!: (e: unknown) => void;
    submitFormPanelMock.mockReturnValueOnce(
      new Promise((resolve) => {
        resolveB = resolve;
      }),
    );
    submitFormPanelMock.mockReturnValueOnce(
      new Promise((_resolve, reject) => {
        rejectC = reject;
      }),
    );
    fireEvent.click(increaseButton); // B
    fireEvent.click(increaseButton); // C
    await waitFor(() => expect(submitFormPanelMock).toHaveBeenCalledTimes(3));
    await waitFor(() => expect(control).toHaveAttribute("aria-valuenow", "15")); // A(5)+B(5)+C(5)

    // B settles success -- map still has C outstanding, so no new fetch is dispatched.
    await act(async () => {
      resolveB({
        rows: [{ id: "b", seq: 1, updatedAt: "now" }],
        updatedAt: "now",
        deniedPipelines: [],
      });
      await Promise.resolve();
      await Promise.resolve();
    });
    expect(fetchFieldAggregateMock).toHaveBeenCalledTimes(1);
    expect(control).toHaveAttribute("aria-valuenow", "15");

    // C settles with a DEFINITE rejection -- empties the map. C's own delta rolls back
    // immediately, AND (design.md D2) this settle now ALSO dispatches its own reconciliation
    // fetch (F2), captured below so its resolution can be controlled independently of F1's.
    let resolveF2!: (v: { field: string; op: string; value: number }) => void;
    fetchFieldAggregateMock.mockReturnValueOnce(
      new Promise((resolve) => {
        resolveF2 = resolve;
      }),
    );
    await act(async () => {
      rejectC(axiosErrorWith(500, {}));
      await Promise.resolve();
      await Promise.resolve();
    });
    expect(fetchFieldAggregateMock).toHaveBeenCalledTimes(2);
    await waitFor(() => expect(control).toHaveAttribute("aria-valuenow", "10")); // A(5)+B(5)

    // F1 (from A) finally resolves with a value that predates B's own commit -- it must be
    // discarded: `reconcileGeneration` moved twice since F1 was dispatched (B's success, C's
    // rejection), so F1's `myGen` no longer matches.
    await act(async () => {
      resolveF1({ field: "delta", op: "sum", value: 5 });
      await Promise.resolve();
      await Promise.resolve();
    });
    expect(control).toHaveAttribute("aria-valuenow", "10");

    // F2 (from C's own rejection settle) resolves last and IS applied -- it's the current
    // generation's own fetch, not a stale one, and applying it never disturbs C's own
    // already-set field error (design.md D3a -- `reconcileValue`, not `setValue`).
    await act(async () => {
      resolveF2({ field: "delta", op: "sum", value: 10 });
      await Promise.resolve();
      await Promise.resolve();
    });
    expect(control).toHaveAttribute("aria-valuenow", "10");
    expect(control).toHaveAttribute("aria-invalid", "true");
  });
});

// HEL-1172 1.3c — a two-pipeline denial pushes ONE toast whose per-row run action targets only its
// own pipeline and consumes only its own row's action from THAT toast.
describe("FormPanelView multi-denial toast (HEL-1172)", () => {
  beforeEach(() => {
    fetchDatasetSchemaMock.mockReset();
    submitFormPanelMock.mockReset();
  });

  it("clicking row 2's run action runs pipeline 2 only and removes only row 2's action", async () => {
    runPipelineMock.mockResolvedValue({ id: "run-1" } as never);
    submitFormPanelMock.mockResolvedValueOnce({
      rows: [{ id: "r1", seq: 0, updatedAt: "now" }],
      updatedAt: "now",
      deniedPipelines: [
        {
          pipelineId: "pA",
          name: "Alpha",
          reasons: [{ code: "steps-above-bound", detail: "too many steps" }],
          canRun: true,
        },
        {
          pipelineId: "pB",
          name: "Beta",
          reasons: [{ code: "steps-above-bound", detail: "too many steps" }],
          canRun: true,
        },
      ],
    });
    fetchDatasetSchemaMock.mockResolvedValueOnce({ fields: schemaFields });
    const { store } = renderWithStore(
      <>
        <FormPanelView formOwnerId="user-1" title="My form" panelId="panel-1" config={config} />
        <ToastViewport />
      </>,
    );
    await screen.findByRole("form", { name: "My form" });
    fireEvent.change(screen.getByRole("textbox", { name: "Note" }), { target: { value: "hi" } });
    fireEvent.click(screen.getByRole("button", { name: /submit/i }));

    const runB = await screen.findByRole("button", { name: "Run to update: Beta" });
    expect(store.getState().toasts.items).toHaveLength(1);
    fireEvent.click(runB);

    await waitFor(() => expect(runPipelineMock).toHaveBeenCalledTimes(1));
    expect(runPipelineMock).toHaveBeenCalledWith("pB");
    expect(screen.queryByRole("button", { name: "Run to update: Beta" })).toBeNull();
    expect(screen.getByRole("button", { name: "Run to update: Alpha" })).toBeInTheDocument();
    const toast = store.getState().toasts.items.find((t: Toast) => t.items !== undefined);
    expect(toast?.items?.map((i: ToastListItem) => [i.key, i.action !== undefined])).toEqual([
      ["pA", true],
      ["pB", false],
    ]);
  });
});
