import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { Provider } from "react-redux";
import { configureStore } from "@reduxjs/toolkit";
import { AxiosError, type AxiosResponse } from "axios";

import { PipelineScheduleDialog } from "./PipelineScheduleDialog";
import { pipelinesReducer } from "../../state/pipelinesSlice";
import { getLiveScheduleLimits, putPipelineSchedule } from "../../services/pipelineService";
import type { PipelineSchedule } from "../../types/pipelineSchedule";

jest.mock("../../services/pipelineService", () => ({
  getLiveScheduleLimits: jest.fn(),
  putPipelineSchedule: jest.fn(),
  deletePipelineSchedule: jest.fn(),
}));

const limitsMock = jest.mocked(getLiveScheduleLimits);
const putMock = jest.mocked(putPipelineSchedule);

const schedule = (over: Partial<PipelineSchedule> = {}): PipelineSchedule => ({
  id: "s",
  pipelineId: "p-1",
  kind: "interval",
  expression: "10s",
  enabled: true,
  timezone: "UTC",
  nextRunAt: null,
  lastRunAt: null,
  createdAt: "",
  updatedAt: "",
  ...over,
});

function renderDialog(current: PipelineSchedule | null, sourceType = "csv") {
  const store = configureStore({
    reducer: {
      pipelines: pipelinesReducer,
      sources: (state = { items: [{ id: "src-1", type: sourceType }] }) => state,
    } as never,
  });
  render(
    <Provider store={store}>
      <PipelineScheduleDialog
        pipelineId="p-1"
        schedule={current}
        roots={[{ id: "r", dataSourceId: "src-1", dataSourceName: "Src" }]}
        open
        onClose={jest.fn()}
      />
    </Provider>,
  );
}

const save = () => fireEvent.click(screen.getByRole("button", { name: "Save" }));

beforeAll(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
});

beforeEach(() => {
  jest.clearAllMocks();
  limitsMock.mockResolvedValue({ minIntervalSeconds: 5, maxLive: 3, usedLive: 1 });
});

describe("PipelineScheduleDialog live schedules", () => {
  it("states the minimum and how many live schedules are left", async () => {
    renderDialog(schedule({ expression: "2m" }));
    expect(limitsMock).not.toHaveBeenCalled();
    renderDialog(schedule({ enabled: false }));
    expect(await screen.findByText("You have 2 of 3 live schedules left.")).toBeInTheDocument();
    expect(screen.getByText(/The shortest interval is 5 seconds\./)).toBeInTheDocument();
    expect(
      screen.getByText(
        "If nobody has had its dashboard open for 5 minutes, it slows to once a minute.",
      ),
    ).toBeInTheDocument();
  });

  it("says an enabled live schedule already counts as one of them", async () => {
    renderDialog(schedule());
    expect(
      await screen.findByText(
        "This schedule already counts as one of them. You have 2 of 3 live schedules left.",
      ),
    ).toBeInTheDocument();
  });

  it("says when every live schedule is in use", async () => {
    limitsMock.mockResolvedValue({ minIntervalSeconds: 5, maxLive: 3, usedLive: 3 });
    renderDialog(schedule({ enabled: false }));
    expect(
      await screen.findByText(
        "You have used all 3 of your live schedules. 1 minute or slower still works.",
      ),
    ).toBeInTheDocument();
  });

  it("tells a plan without live schedules that 1 minute or slower works", async () => {
    limitsMock.mockResolvedValue({ minIntervalSeconds: 5, maxLive: 0, usedLive: 0 });
    renderDialog(schedule());
    expect(
      await screen.findByText(
        "Your plan does not include live schedules (under 1 minute). 1 minute or slower works.",
      ),
    ).toBeInTheDocument();
  });

  it.each(["rest_api", "sql", "twitch"])("hints at the provider's limits for %s", async (type) => {
    renderDialog(schedule(), type);
    expect(
      await screen.findByText(/provider's own request limits still apply/),
    ).toBeInTheDocument();
  });

  it("gives no provider hint for a file source", async () => {
    renderDialog(schedule(), "csv");
    await screen.findByText(/live schedules left/);
    expect(screen.queryByText(/request limits still apply/)).not.toBeInTheDocument();
  });

  it("refuses under 5 seconds before saving", async () => {
    renderDialog(schedule());
    await screen.findByText(/live schedules left/);
    fireEvent.change(screen.getByRole("spinbutton", { name: "Interval number" }), {
      target: { value: "4" },
    });
    save();
    expect(screen.getByText("The shortest interval is 5 seconds.")).toBeInTheDocument();
    expect(putMock).not.toHaveBeenCalled();
  });

  it("lets a paused schedule below the minimum be saved", async () => {
    putMock.mockResolvedValue(schedule({ expression: "1s", enabled: false }));
    renderDialog(schedule({ expression: "1s", enabled: false }));
    save();
    await waitFor(() => expect(putMock).toHaveBeenCalled());
  });

  it("shows the server's 409 message inline and stays open", async () => {
    const message = "This pipeline cannot have a live schedule. An AI step cannot run on it.";
    putMock.mockRejectedValue(
      new AxiosError("conflict", undefined, undefined, undefined, {
        status: 409,
        data: { message, code: "LIVE_SCHEDULE_NOT_ALLOWED" },
      } as AxiosResponse),
    );
    renderDialog(schedule());
    save();
    expect(await screen.findByText(message)).toBeInTheDocument();
    expect(screen.getByRole("spinbutton", { name: "Interval number" })).toHaveValue(10);
  });

  it("asks only for a longer interval when the former one was too fast", () => {
    renderDialog(
      schedule({ expression: "1m", slowedFrom: "1s", slowedReason: "It was too fast." }),
    );
    expect(screen.getByRole("status")).toHaveTextContent(
      "To run it faster again, save an interval of 5 seconds or more.",
    );
    expect(screen.getByRole("status")).not.toHaveTextContent("fix that");
  });

  it("names the server's minimum, not the built-in one, for a former interval below it", async () => {
    limitsMock.mockResolvedValue({ minIntervalSeconds: 10, maxLive: 3, usedLive: 0 });
    renderDialog(
      schedule({ expression: "1m", slowedFrom: "7s", slowedReason: "It was too fast." }),
    );
    await waitFor(() =>
      expect(screen.getByRole("status")).toHaveTextContent(
        "To run it faster again, save an interval of 10 seconds or more.",
      ),
    );
  });

  it("says what a slowed schedule was, why, and how to get it back", () => {
    renderDialog(
      schedule({
        expression: "1m",
        slowedFrom: "10s",
        slowedReason: "Your plan does not include live schedules.",
      }),
    );
    expect(screen.getByRole("status")).toHaveTextContent(
      "Slowed to every 1m. It was every 10s.Your plan does not include live schedules.To run it faster again, fix that, then save the interval you want.",
    );
  });
});
