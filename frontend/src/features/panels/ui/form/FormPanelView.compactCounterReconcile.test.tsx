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
import type { FormPanelConfig } from "../../types/panel";
import { renderWithStore, axiosErrorWith } from "../../test/FormPanelViewHelpers";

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

  // ── HEL-1169 tasks.md Section 2 — implementation-verifying tests ──────────────────────────

  // 2.4: when the settle that empties the pending set is itself indeterminate, AND the resulting
  // reconciliation fetch also fails, the optimistic value is left as-is (never discarded) and the
  // assertive region announces an unconfirmed state, distinct from a definite rejection's wording.
  it("HEL-1169 2.4: an indeterminate failure whose own reconciliation fetch also fails leaves the value and announces 'couldn't confirm'", async () => {
    submitFormPanelMock.mockRejectedValueOnce(new Error("Network Error"));
    fetchFieldAggregateMock.mockRejectedValueOnce(new Error("aggregate refetch failed"));
    const control = await renderCompact();

    fireEvent.click(screen.getByRole("button", { name: /increase widgets/i }));

    await waitFor(() => expect(fetchFieldAggregateMock).toHaveBeenCalledWith("ds-2", "delta"));
    // The optimistic value is never rolled back for an indeterminate failure, and stays put even
    // when the follow-up reconciliation fetch can't confirm it.
    expect(control).toHaveAttribute("aria-valuenow", "5");
    await waitFor(() =>
      expect(document.querySelector(".form-panel-view__alert")).toHaveTextContent(
        /couldn't confirm/i,
      ),
    );
    expect(document.querySelector(".form-panel-view__alert")).not.toHaveTextContent(
      /could not be completed/i,
    );
  });

  // 2.5: a field-associated rejection error is cleared unconditionally by the NEXT successful
  // settle — even when that success's own trailing reconciliation fetch fails, since relying on
  // the fetch's own outcome would leave a stale `aria-invalid` indefinitely (design.md D3, CR3).
  it("HEL-1169 2.5: a successful settle clears a prior rejection's aria-invalid even when its own reconciliation fetch fails", async () => {
    submitFormPanelMock.mockRejectedValueOnce(
      axiosErrorWith(400, { fieldErrors: [{ field: "delta", reason: "delta must be positive" }] }),
    );
    fetchFieldAggregateMock.mockRejectedValueOnce(new Error("aggregate refetch failed"));
    const control = await renderCompact();

    fireEvent.click(screen.getByRole("button", { name: /increase widgets/i }));
    await waitFor(() => expect(control).toHaveAttribute("aria-invalid", "true"));

    submitFormPanelMock.mockResolvedValueOnce({
      rows: [{ id: "r1", seq: 0, updatedAt: "now" }],
      updatedAt: "now",
      deniedPipelines: [],
    });
    fetchFieldAggregateMock.mockRejectedValueOnce(new Error("aggregate refetch failed again"));
    fireEvent.click(screen.getByRole("button", { name: /increase widgets/i }));

    await waitFor(() => expect(control).not.toHaveAttribute("aria-invalid", "true"));
    // A success's own trailing fetch failure stays silent -- no "couldn't confirm" announcement,
    // exactly the existing accepted silent-swallow behavior (design.md D4).
    expect(document.querySelector(".form-panel-view__alert")).not.toHaveTextContent(
      /couldn't confirm/i,
    );
  });

  // 2.6: a burst that happens to quiesce on a DEFINITE-REJECTION settle must still reconcile an
  // earlier sibling's indeterminate outcome within the same burst (design.md D2, round-1
  // design-gate CR2) -- not just the success/indeterminate branches.
  it("HEL-1169 2.6: a burst that quiesces on a definite-rejection settle still reconciles an earlier sibling's indeterminate outcome", async () => {
    let rejectA!: (e: unknown) => void;
    let rejectB!: (e: unknown) => void;
    submitFormPanelMock.mockReturnValueOnce(
      new Promise((_resolve, reject) => {
        rejectA = reject;
      }),
    );
    submitFormPanelMock.mockReturnValueOnce(
      new Promise((_resolve, reject) => {
        rejectB = reject;
      }),
    );
    const control = await renderCompact();
    const increaseButton = screen.getByRole("button", { name: /increase widgets/i });

    fireEvent.click(increaseButton); // A
    fireEvent.click(increaseButton); // B
    await waitFor(() => expect(submitFormPanelMock).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(control).toHaveAttribute("aria-valuenow", "10")); // A(5)+B(5)

    // A settles indeterminate first -- sibling B still pending, so no fetch dispatched yet, and
    // A's own optimistic delta is NOT rolled back.
    await act(async () => {
      rejectA(new Error("Network Error"));
      await Promise.resolve();
      await Promise.resolve();
    });
    expect(fetchFieldAggregateMock).not.toHaveBeenCalled();
    expect(control).toHaveAttribute("aria-valuenow", "10");

    // B settles with a DEFINITE rejection second -- empties the pending set. B's own delta rolls
    // back, AND the reconciliation fetch fires (fixing the pre-HEL-1169 gap where a burst that
    // quiesced on a rejection never reconciled A's own indeterminate outcome at all). The
    // resolved aggregate (8) differs from what local rollback math alone would produce (5),
    // proving this is a real server-confirmed correction, not leftover optimistic arithmetic.
    fetchFieldAggregateMock.mockResolvedValueOnce({ field: "delta", op: "sum", value: 8 });
    await act(async () => {
      rejectB(axiosErrorWith(500, {}));
      await Promise.resolve();
      await Promise.resolve();
    });
    await waitFor(() => expect(fetchFieldAggregateMock).toHaveBeenCalledWith("ds-2", "delta"));
    await waitFor(() => expect(control).toHaveAttribute("aria-valuenow", "8"));
  });

  // 2.8: the single most common real-world path for AC #1 -- an isolated rejected click, no
  // sibling in flight, whose own trailing reconciliation fetch SUCCEEDS. The fix (design.md D3a,
  // round-2 design-gate CR1) is that `reconcileValue` (not `setValue`) applies the fetched total,
  // so this success can never incidentally clear the rejection's own `aria-invalid`.
  it("HEL-1169 2.8: a rejected click's own successful trailing reconciliation does not clear its aria-invalid (primary path)", async () => {
    submitFormPanelMock.mockRejectedValueOnce(
      axiosErrorWith(400, { fieldErrors: [{ field: "delta", reason: "delta must be positive" }] }),
    );
    // Differs from the post-rollback local value (0) so a later assertion can distinguish
    // "reconciliation actually applied" from "the value just happened to already be right".
    fetchFieldAggregateMock.mockResolvedValueOnce({ field: "delta", op: "sum", value: 20 });
    const control = await renderCompact();

    fireEvent.click(screen.getByRole("button", { name: /increase widgets/i }));

    // Rollback and the trailing reconciliation fetch can resolve close enough together that an
    // intermediate "0" is never observed as its own distinct state (real timers, not asserted
    // here) -- what matters is the FINAL state once reconciliation has applied (20, not 0 or 5).
    await waitFor(() => expect(control).toHaveAttribute("aria-valuenow", "20")); // reconciled
    // The reconciliation fetch succeeded and updated the TOTAL -- but must not have cleared the
    // rejection's own error state.
    expect(control).toHaveAttribute("aria-invalid", "true");
    expect(control).toHaveAccessibleDescription(/delta must be positive/i);
  });

  // HEL-1819 (a): an earlier burst's rejection, then a LATER burst that fails with no response and whose
  // reconciliation fetch succeeds, must leave the control valid (no stale aria-invalid with an empty description).
  it("HEL-1819 a: a rejection, then a no-response failure whose reconcile succeeds, leaves the control not aria-invalid", async () => {
    submitFormPanelMock.mockRejectedValueOnce(
      axiosErrorWith(400, { fieldErrors: [{ field: "delta", reason: "delta must be positive" }] }),
    );
    fetchFieldAggregateMock.mockResolvedValueOnce({ field: "delta", op: "sum", value: 0 });
    const control = await renderCompact();

    fireEvent.click(screen.getByRole("button", { name: /increase widgets/i }));
    await waitFor(() => expect(control).toHaveAttribute("aria-invalid", "true"));
    await waitFor(() => expect(fetchFieldAggregateMock).toHaveBeenCalledTimes(1));

    submitFormPanelMock.mockRejectedValueOnce(new Error("Network Error"));
    fetchFieldAggregateMock.mockResolvedValueOnce({ field: "delta", op: "sum", value: 5 });
    fireEvent.click(screen.getByRole("button", { name: /increase widgets/i }));

    await waitFor(() => expect(fetchFieldAggregateMock).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(control).toHaveAttribute("aria-valuenow", "5"));
    await waitFor(() => expect(control).not.toHaveAttribute("aria-invalid", "true"));
  });

  // HEL-1819 (b), a GUARD: a rejection settled in the SAME burst keeps its error after the burst's reconcile is
  // applied (failable by dropping the burst guard in `FormPanelView`'s indeterminate branch).
  it("HEL-1819 b: a rejection in the same burst keeps aria-invalid and its alert text after a successful reconcile", async () => {
    let rejectA!: (e: unknown) => void;
    let rejectB!: (e: unknown) => void;
    submitFormPanelMock.mockReturnValueOnce(
      new Promise((_resolve, reject) => {
        rejectA = reject;
      }),
    );
    submitFormPanelMock.mockReturnValueOnce(
      new Promise((_resolve, reject) => {
        rejectB = reject;
      }),
    );
    fetchFieldAggregateMock.mockResolvedValueOnce({ field: "delta", op: "sum", value: 5 });
    const control = await renderCompact();

    fireEvent.click(screen.getByRole("button", { name: /increase widgets/i }));
    fireEvent.click(screen.getByRole("button", { name: /increase widgets/i }));
    await waitFor(() => expect(submitFormPanelMock).toHaveBeenCalledTimes(2));

    await act(async () => {
      rejectA(
        axiosErrorWith(400, {
          fieldErrors: [{ field: "delta", reason: "delta must be positive" }],
        }),
      );
      await Promise.resolve();
      await Promise.resolve();
    });
    await waitFor(() => expect(control).toHaveAttribute("aria-invalid", "true"));
    await act(async () => {
      rejectB(new Error("Network Error"));
      await Promise.resolve();
      await Promise.resolve();
    });

    await waitFor(() => expect(fetchFieldAggregateMock).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(control).toHaveAttribute("aria-valuenow", "5"));
    expect(control).toHaveAttribute("aria-invalid", "true");
    expect(document.querySelector(".form-panel-view__alert")).toHaveTextContent(
      "delta must be positive",
    );
  });

  // HEL-1819 (c), a GUARD: a no-response failure whose reconcile fails never clears an earlier rejection's error
  // (failable by calling the clear from the catch path).
  it("HEL-1819 c: a failed reconcile after a no-response failure does not clear an earlier rejection's error", async () => {
    submitFormPanelMock.mockRejectedValueOnce(
      axiosErrorWith(400, { fieldErrors: [{ field: "delta", reason: "delta must be positive" }] }),
    );
    fetchFieldAggregateMock.mockResolvedValueOnce({ field: "delta", op: "sum", value: 0 });
    const control = await renderCompact();

    fireEvent.click(screen.getByRole("button", { name: /increase widgets/i }));
    await waitFor(() => expect(control).toHaveAttribute("aria-invalid", "true"));
    await waitFor(() => expect(fetchFieldAggregateMock).toHaveBeenCalledTimes(1));

    submitFormPanelMock.mockRejectedValueOnce(new Error("Network Error"));
    fetchFieldAggregateMock.mockRejectedValueOnce(new Error("aggregate refetch failed"));
    fireEvent.click(screen.getByRole("button", { name: /increase widgets/i }));

    await waitFor(() => expect(fetchFieldAggregateMock).toHaveBeenCalledTimes(2));
    await waitFor(() =>
      expect(document.querySelector(".form-panel-view__alert")).toHaveTextContent(
        /couldn't confirm/i,
      ),
    );
    expect(control).toHaveAttribute("aria-invalid", "true");
  });

  it("resetOnSuccess: false is respected — the compact layout never wipes the tally after a click", async () => {
    submitFormPanelMock.mockResolvedValueOnce({
      rows: [{ id: "r1", seq: 0, updatedAt: "now" }],
      updatedAt: "now",
      deniedPipelines: [],
    });
    fetchFieldAggregateMock.mockResolvedValueOnce({ field: "delta", op: "sum", value: 5 });
    const control = await renderCompact();

    fireEvent.click(screen.getByRole("button", { name: /increase widgets/i }));

    await waitFor(() => expect(control).toHaveAttribute("aria-valuenow", "5"));
  });
});
