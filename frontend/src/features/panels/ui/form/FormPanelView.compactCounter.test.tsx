// HEL-1085/HEL-1087 — loading skeleton, InlineError + Retry (re-fetches), authored field order,
// and the submit path: success, client-side block, server field errors, transport failure,
// preserved input on rejection, and computed-ARIA-only assertions (C1).

import { act, cleanup, fireEvent, screen, waitFor } from "@testing-library/react";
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

  it("2.1/2.3: a single counter field renders the compact layout, not the standard Submit-button form", async () => {
    await renderCompact();
    expect(screen.queryByRole("form")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Submit" })).not.toBeInTheDocument();
  });

  it("2.3: zero fields, one non-counter field, and 2+ fields (incl. a counter) all keep the standard layout", async () => {
    const zeroFieldConfig: FormPanelConfig = {
      dataSourceId: "ds-3",
      fields: [],
      submit: { writeMode: "append" },
    };
    fetchDatasetSchemaMock.mockResolvedValueOnce({ fields: [] });
    renderWithStore(
      <FormPanelView
        formOwnerId="user-1"
        title="Empty"
        panelId="panel-3"
        config={zeroFieldConfig}
      />,
    );
    await screen.findByRole("form", { name: "Empty" });
    expect(screen.queryByRole("spinbutton")).not.toBeInTheDocument();
    cleanup();

    const oneNonCounterConfig: FormPanelConfig = {
      dataSourceId: "ds-4",
      fields: [{ sourceField: "note", control: "text", label: "Note" }],
      submit: { writeMode: "append" },
    };
    fetchDatasetSchemaMock.mockResolvedValueOnce({
      fields: [{ name: "note", type: "string" as const, required: false }],
    });
    renderWithStore(
      <FormPanelView
        formOwnerId="user-1"
        title="Note form"
        panelId="panel-4"
        config={oneNonCounterConfig}
      />,
    );
    await screen.findByRole("form", { name: "Note form" });
    cleanup();

    const twoFieldConfig: FormPanelConfig = {
      dataSourceId: "ds-5",
      fields: [
        { sourceField: "note", control: "text", label: "Note" },
        { sourceField: "delta", control: "counter", label: "Delta" },
      ],
      submit: { writeMode: "append" },
    };
    fetchDatasetSchemaMock.mockResolvedValueOnce({
      fields: [
        { name: "note", type: "string" as const, required: false },
        { name: "delta", type: "integer" as const, required: false },
        { name: "occurred_at", type: "timestamp" as const, required: false },
        { name: "value", type: "integer" as const, required: false },
      ],
    });
    renderWithStore(
      <FormPanelView
        formOwnerId="user-1"
        title="Mixed form"
        panelId="panel-5"
        config={twoFieldConfig}
      />,
    );
    await screen.findByRole("form", { name: "Mixed form" });
    // The embedded counter renders via the standard layout's shared Submit button, not per-click.
    expect(screen.getByRole("button", { name: "Submit" })).toBeInTheDocument();
  });

  it("2.4: a counter embedded in a multi-field form never submits on its own +/- activation, and never touches sibling fields", async () => {
    const twoFieldConfig: FormPanelConfig = {
      dataSourceId: "ds-6",
      fields: [
        { sourceField: "note", control: "text", label: "Note", required: true },
        { sourceField: "delta", control: "counter", label: "Delta" },
      ],
      submit: { writeMode: "append" },
    };
    fetchDatasetSchemaMock.mockResolvedValueOnce({
      fields: [
        { name: "note", type: "string" as const, required: false },
        { name: "delta", type: "integer" as const, required: false },
        { name: "occurred_at", type: "timestamp" as const, required: false },
        { name: "value", type: "integer" as const, required: false },
      ],
    });
    renderWithStore(
      <FormPanelView
        formOwnerId="user-1"
        title="Mixed form"
        panelId="panel-6"
        config={twoFieldConfig}
      />,
    );
    await screen.findByRole("form", { name: "Mixed form" });

    fireEvent.click(screen.getByRole("button", { name: /increase delta/i }));

    expect(submitFormPanelMock).not.toHaveBeenCalled();
    const noteField = screen.getByRole("textbox", { name: "Note" });
    expect(noteField).not.toHaveAttribute("aria-invalid", "true");
  });

  it("1.2/1.3/4.1: +/- immediately submits the configured step as a delta and accumulates the displayed value", async () => {
    submitFormPanelMock.mockResolvedValue({
      rows: [{ id: "r1", seq: 0, updatedAt: "now" }],
      updatedAt: "now",
      deniedPipelines: [],
    });
    fetchFieldAggregateMock.mockResolvedValueOnce({ field: "delta", op: "sum", value: 5 });
    fetchFieldAggregateMock.mockResolvedValueOnce({ field: "delta", op: "sum", value: 0 });
    const control = await renderCompact();
    expect(control).toHaveAttribute("aria-valuenow", "0");

    fireEvent.click(screen.getByRole("button", { name: /increase widgets/i }));
    await waitFor(() =>
      expect(submitFormPanelMock).toHaveBeenCalledWith("panel-2", { delta: 5 }, {}),
    );
    await waitFor(() => expect(control).toHaveAttribute("aria-valuenow", "5"));

    fireEvent.click(screen.getByRole("button", { name: /decrease widgets/i }));
    await waitFor(() =>
      expect(submitFormPanelMock).toHaveBeenCalledWith("panel-2", { delta: -5 }, {}),
    );
    await waitFor(() => expect(control).toHaveAttribute("aria-valuenow", "0"));
  });

  // HEL-1169: updated from a response-less `Error` to a definite (axios, response-carrying)
  // rejection — under the new classification (design.md D1) a response-less failure is
  // indeterminate and must NOT roll back (see 1.1 above, which covers that case); this test's own
  // intent ("a rejected submit reverts the tally") is preserved by making the rejection definite.
  it("1.3/4.3: a rejected increment reverts the optimistic tally and writes nothing", async () => {
    submitFormPanelMock.mockRejectedValueOnce(axiosErrorWith(500, {}));
    fetchFieldAggregateMock.mockRejectedValueOnce(new Error("aggregate refetch failed"));
    const control = await renderCompact();

    fireEvent.click(screen.getByRole("button", { name: /increase widgets/i }));

    await waitFor(() => expect(submitFormPanelMock).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(control).toHaveAttribute("aria-valuenow", "0"));
    // Two `role="alert"` regions now co-exist on a rejection (the shared alert region AND the
    // field-associated error `FormField` renders once `aria-invalid` is set) -- scoped to the
    // shared region specifically, matching this test's own original intent.
    expect(document.querySelector(".form-panel-view__alert")).toHaveTextContent(
      /could not be completed/i,
    );
  });

  // ── HEL-1169 tasks.md Section 1 — red-first: prove the defect before fixing it ────────────

  // 1.1: a network failure with no response, AFTER the server actually committed the write
  // (the aggregate mock already reflects the new total), must reconcile to the true total —
  // not roll back a write that persisted. Red against pre-HEL-1169 code: the old catch branch
  // treats every rejection identically and always subtracts the click's own delta, so the old
  // behavior displays "0" here, not the persisted "5".
  it("HEL-1169 1.1: a lost acknowledgement after a committed write reconciles to the true total, not a rollback", async () => {
    submitFormPanelMock.mockRejectedValueOnce(new Error("Network Error"));
    fetchFieldAggregateMock.mockResolvedValueOnce({ field: "delta", op: "sum", value: 5 });
    const control = await renderCompact();

    fireEvent.click(screen.getByRole("button", { name: /increase widgets/i }));

    await waitFor(() => expect(fetchFieldAggregateMock).toHaveBeenCalledWith("ds-2", "delta"));
    await waitFor(() => expect(control).toHaveAttribute("aria-valuenow", "5"));
    // Indeterminate settles are silent unless their own trailing reconciliation fetch also
    // fails (design.md D4) — this one succeeds, so nothing is announced.
    expect(document.querySelector(".form-panel-view__alert")).toHaveTextContent("");
  });

  // 1.2: a definite rejection (a real HTTP response) must still roll back AND associate the
  // error with the counter control itself via computed `aria-invalid`/`aria-describedby` — not
  // just the shared alert region's text. Red against pre-HEL-1169 code: today the compact
  // counter path never calls `setExternalErrors`, so the control never gets `aria-invalid`.
  it("HEL-1169 1.2: a definite rejection rolls back and marks the counter control invalid via computed ARIA", async () => {
    submitFormPanelMock.mockRejectedValueOnce(
      axiosErrorWith(400, {
        message: "bad",
        fieldErrors: [{ field: "delta", reason: "delta must be positive" }],
      }),
    );
    const control = await renderCompact();

    fireEvent.click(screen.getByRole("button", { name: /increase widgets/i }));

    await waitFor(() => expect(control).toHaveAttribute("aria-valuenow", "0"));
    await waitFor(() => expect(control).toHaveAttribute("aria-invalid", "true"));
    expect(control).toHaveAccessibleDescription(/delta must be positive/i);
  });

  // HEL-1818: a compact counter's definite rejection is rendered and announced exactly once -- in the
  // always-mounted assertive region -- and the control is described by that region. "Once" is scoped
  // to the panel container (not the document), excluding any toast region.
  it("HEL-1818: a rejected compact counter step renders and announces the message exactly once", async () => {
    submitFormPanelMock.mockRejectedValueOnce(
      axiosErrorWith(400, { fieldErrors: [{ field: "delta", reason: "delta must be positive" }] }),
    );
    const control = await renderCompact();
    const panel = document.querySelector(".form-panel-view__compact-counter") as HTMLElement;

    fireEvent.click(screen.getByRole("button", { name: /increase widgets/i }));
    await waitFor(() => expect(control).toHaveAttribute("aria-invalid", "true"));

    const alert = panel.querySelector(".form-panel-view__alert") as HTMLElement;
    expect(alert).toHaveTextContent("delta must be positive");
    expect(panel.textContent?.match(/delta must be positive/g)).toHaveLength(1);
    const alertsWithMessage = Array.from(panel.querySelectorAll('[role="alert"]')).filter((el) =>
      el.textContent?.includes("delta must be positive"),
    );
    expect(alertsWithMessage).toEqual([alert]);
    expect(panel.querySelector(".ui-form-field__error")).toBeNull();
    expect(alert.id).not.toBe("");
    expect(control.getAttribute("aria-describedby")).toContain(alert.id);
    expect(control).toHaveAccessibleDescription("delta must be positive");
    // The polite region stays mounted with its role.
    expect(panel.querySelector('p[role="status"].form-panel-view__status')).not.toBeNull();
  });

  it("HEL-1818: a repeated identical rejection empties the alert at the next step's start and refills it, still once", async () => {
    submitFormPanelMock.mockRejectedValueOnce(
      axiosErrorWith(400, { fieldErrors: [{ field: "delta", reason: "delta must be positive" }] }),
    );
    const control = await renderCompact();
    const panel = document.querySelector(".form-panel-view__compact-counter") as HTMLElement;
    const alert = panel.querySelector(".form-panel-view__alert") as HTMLElement;

    fireEvent.click(screen.getByRole("button", { name: /increase widgets/i }));
    await waitFor(() => expect(alert).toHaveTextContent("delta must be positive"));

    // Hold the second submit pending so the emptied alert is observable before it is refilled.
    let rejectSecond!: (e: unknown) => void;
    submitFormPanelMock.mockReturnValueOnce(
      new Promise((_resolve, reject) => {
        rejectSecond = reject;
      }),
    );
    fireEvent.click(screen.getByRole("button", { name: /increase widgets/i }));
    await waitFor(() => expect(submitFormPanelMock).toHaveBeenCalledTimes(2));
    expect(alert.textContent).toBe("");
    expect(panel.textContent?.match(/delta must be positive/g) ?? []).toHaveLength(0);

    await act(async () => {
      rejectSecond(
        axiosErrorWith(400, {
          fieldErrors: [{ field: "delta", reason: "delta must be positive" }],
        }),
      );
      await Promise.resolve();
      await Promise.resolve();
    });
    await waitFor(() => expect(alert).toHaveTextContent("delta must be positive"));
    expect(panel.textContent?.match(/delta must be positive/g)).toHaveLength(1);
    expect(panel.querySelector(".ui-form-field__error")).toBeNull();
    expect(control).toHaveAccessibleDescription("delta must be positive");
  });
});
