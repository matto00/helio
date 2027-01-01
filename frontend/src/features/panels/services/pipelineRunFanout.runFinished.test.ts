import { onRunFinished } from "../../../services/runFinished";
import { runStreamHarness } from "../test/runStreamHarness";

// HEL-517: the dashboard's shared run stream also tells the alert inbox that a run ended.
const h = runStreamHarness();

describe("pipelineRunFanout and runFinished", () => {
  it("reports a run that ends on the stream", async () => {
    const ended = jest.fn();
    const off = onRunFinished(ended);
    await h.open("pipe-ended");

    await h.run("pipe-ended", "run-1");

    expect(ended).toHaveBeenCalledTimes(1);
    off();
  });
});
