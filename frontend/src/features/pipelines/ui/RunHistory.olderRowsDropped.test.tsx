// HEL-606: a run that read a source which had dropped rows is shown wherever truncation is shown: the live and persisted notice (the
// server composes it) and the partial mark of the run history.

import { render, screen } from "@testing-library/react";

import { RunHistoryModal } from "./RunHistoryModal";
import { SpineLastRunMeta } from "./spine/SpineRunStatus";
import { SpineStatusStrip } from "./spine/SpineStatusStrip";
import type { PipelineRunRecord } from "../types/pipelineStep";

const notice =
  'Source "events" keeps only its newest rows: this run read 10,000, and 1,234 older rows have been dropped. Results computed ' +
  "from this run — including any filter, sort, or aggregate — describe only that partial population, not the full source.";

const record = {
  id: "r1",
  pipelineId: "p1",
  status: "succeeded",
  startedAt: "2026-12-05T10:00:00Z",
  completedAt: "2026-12-05T10:00:01Z",
  rowCount: 10000,
  assertions: { total: 0, passed: 0, failed: 0, failures: [] },
  truncation: {
    truncated: true,
    reads: [{ dataSourceName: "events", rowsRead: 10000, rowCap: 10000, olderRowsDropped: 1234 }],
    notice,
  },
} as unknown as PipelineRunRecord;

beforeAll(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
});

describe("a run over a source that dropped older rows", () => {
  it("is marked partial in the run history", () => {
    render(
      <RunHistoryModal runs={[record]} view="fresh" onRetry={jest.fn()} onClose={jest.fn()} />,
    );
    expect(screen.getByText("⚠ Partial")).toBeInTheDocument();
  });

  // The run read every row the source holds; the missing ones were dropped earlier. No mark may say the source was not read.
  it("names the partial mark without saying the source was left unread", () => {
    render(
      <SpineLastRunMeta lastRunAt={record.startedAt} lastRunRowCount={10000} lastRunTruncated />,
    );
    expect(screen.getByRole("img")).toHaveAccessibleName(
      "Partial: results cover only part of the source data",
    );
    expect(screen.getByLabelText("Last run metadata").title).toContain(
      "Partial (not all source data)",
    );
  });

  it("says how many rows were read and dropped in the pipeline page's notice", () => {
    render(
      <SpineStatusStrip
        costVerdict={null}
        onRunToUpdate={jest.fn()}
        truncationNotice={record.truncation!.notice!}
      />,
    );
    expect(screen.getByRole("alert")).toHaveTextContent(
      "this run read 10,000, and 1,234 older rows have been dropped",
    );
  });
});
