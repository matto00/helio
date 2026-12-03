// HEL-1643 (design D5): the run-status chip shows "reconnecting" instead of a frozen "Running…" when the run-events
// stream is stale, and the run POST's terminal result wins over a non-terminal stream status, stale or not.
import { render, screen } from "@testing-library/react";

import { SpineRunStatus, type SpineRunState } from "./SpineRunStatus";

function run(overrides: Partial<SpineRunState>): SpineRunState {
  return {
    sseStatus: null,
    sseRowCount: null,
    sseErrorLog: null,
    sseStale: false,
    runStatus: null,
    runError: null,
    runIsDry: null,
    runRowCount: null,
    ...overrides,
  };
}

describe("SpineRunStatus stale stream (HEL-1643)", () => {
  it("a stale running status reads 'Running… (reconnecting)' with a reconnecting accessible name", () => {
    render(
      <SpineRunStatus run={run({ sseStatus: "running", sseStale: true })} lastRunStatus={null} />,
    );
    const chip = screen.getByLabelText("Run status: running, live updates reconnecting");
    expect(chip).toHaveTextContent("Running… (reconnecting)");
  });

  it("a stale queued status reads 'Queued… (reconnecting)'", () => {
    render(
      <SpineRunStatus run={run({ sseStatus: "queued", sseStale: true })} lastRunStatus={null} />,
    );
    expect(
      screen.getByLabelText("Run status: queued, live updates reconnecting"),
    ).toHaveTextContent("Queued… (reconnecting)");
  });

  it("a stream that dropped before any event (sseStatus null) while the POST shows queued reads reconnecting", () => {
    render(
      <SpineRunStatus
        run={run({ sseStatus: null, sseStale: true, runStatus: "queued" })}
        lastRunStatus={null}
      />,
    );
    expect(
      screen.getByLabelText("Run status: queued, live updates reconnecting"),
    ).toHaveTextContent("Queued… (reconnecting)");
  });

  it("a non-stale running status is unchanged", () => {
    render(<SpineRunStatus run={run({ sseStatus: "running" })} lastRunStatus={null} />);
    const chip = screen.getByLabelText("Run status: running");
    expect(chip).toHaveTextContent(/^Running…$/);
  });

  it.each([true, false])(
    "a succeeded run POST wins over a running stream (stale=%s): no reconnecting marker",
    (sseStale) => {
      render(
        <SpineRunStatus
          run={run({ sseStatus: "running", sseStale, runStatus: "succeeded", runRowCount: 3 })}
          lastRunStatus={null}
        />,
      );
      expect(screen.getByLabelText("Run status: succeeded")).toHaveTextContent(
        "Snapshot replaced: 3 rows",
      );
      expect(screen.queryByText(/reconnecting/)).toBeNull();
    },
  );

  it("a failed run POST wins over a queued stream", () => {
    render(
      <SpineRunStatus
        run={run({ sseStatus: "queued", sseStale: true, runStatus: "failed", runError: "boom" })}
        lastRunStatus={null}
      />,
    );
    expect(screen.getByLabelText("Run status: failed")).toHaveTextContent("Failed: boom");
  });

  it("a terminal stream status is never marked reconnecting", () => {
    render(
      <SpineRunStatus
        run={run({ sseStatus: "succeeded", sseStale: true, sseRowCount: 5 })}
        lastRunStatus={null}
      />,
    );
    expect(screen.getByLabelText("Run status: succeeded")).toHaveTextContent(
      "Snapshot replaced: 5 rows",
    );
  });
});
