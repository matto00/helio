import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { render, screen, within } from "@testing-library/react";

import { MobileRunsTab } from "./mobile/MobileRunsTab";
import { RunHistoryModal } from "./RunHistoryModal";
import type { PipelineRunRecord } from "../types/pipelineStep";
import type { PipelinePageState } from "./spine/PipelineSpineLayout";

// HEL-1901: the run-history record the REAL backend writes (`PagingSeamSpec` asserts these files byte for byte), not a
// hand-built object, so the web client cannot drift from the wire.
const fixture = (name: string): PipelineRunRecord =>
  JSON.parse(
    readFileSync(resolve(__dirname, "../../../../../shared-test-fixtures/paging", name), "utf-8"),
  ) as PipelineRunRecord;

const clamped = fixture("run-history-clamped.json");
const pathMissing = fixture("run-history-path-missing.json");
const clean = fixture("run-history-clean.json");

beforeAll(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
});

function renderModal(runs: PipelineRunRecord[]) {
  render(<RunHistoryModal runs={runs} view="fresh" onRetry={jest.fn()} onClose={jest.fn()} />);
}

function renderMobile(runs: PipelineRunRecord[]) {
  const page = {
    runs,
    runHistoryView: "fresh",
    retryRunHistory: jest.fn(),
    ensureRunHistoryLoaded: jest.fn(),
    runRole: "owner",
  } as unknown as PipelinePageState;
  render(<MobileRunsTab page={page} />);
}

describe.each([
  ["desktop run history modal", renderModal],
  ["mobile runs tab", renderMobile],
])("%s: paged read that stopped early (HEL-1901)", (_name, renderRuns) => {
  it("shows a Stopped early line with the server's message for a clamped source", () => {
    renderRuns([clamped]);
    const list = screen.getByRole("list", { name: "Paging stopped early" });
    expect(within(list).getByText("⚠ Stopped early")).toBeInTheDocument();
    expect(list).toHaveTextContent(
      "paged-clamp: Paging stopped after page 1: the server returned 2 rows when 4 were requested",
    );
    expect(list).toHaveTextContent("set pageSize (or limit) to 2 or lower.");
  });

  it("shows the missing-path message naming the path", () => {
    renderRuns([pathMissing]);
    expect(screen.getByRole("list", { name: "Paging stopped early" })).toHaveTextContent(
      "meta.next was not found in the response",
    );
  });

  it("does not mark the row count as truncated (an early stop is not a row-cap truncation)", () => {
    renderRuns([clamped]);
    expect(screen.queryByText("⚠ Partial")).not.toBeInTheDocument();
  });

  it("renders nothing for a run with no early stop (recorded, empty)", () => {
    renderRuns([clean]);
    expect(screen.queryByRole("list", { name: "Paging stopped early" })).not.toBeInTheDocument();
    expect(screen.queryByText("⚠ Stopped early")).not.toBeInTheDocument();
  });

  it("renders nothing when pagingStops is absent (not recorded), never claiming a clean read", () => {
    const old: PipelineRunRecord = {
      ...clean,
      truncation: { truncated: false, reads: [] },
    };
    renderRuns([old]);
    expect(screen.queryByText("⚠ Stopped early")).not.toBeInTheDocument();
  });

  it("renders nothing for a run with no truncation record at all", () => {
    renderRuns([{ ...clean, truncation: undefined }]);
    expect(screen.queryByText("⚠ Stopped early")).not.toBeInTheDocument();
  });
});
