// HEL-1746 D1-D6: the shared ask body through the real service, thunks and store (only httpClient is mocked). react-markdown is not
// rendered in jest; the stub below renders text and the chips for cited markers, and the real renderer is asserted in e2e.
import { fireEvent, screen } from "@testing-library/react";
import { AxiosError } from "axios";

import { resetProvenanceCache } from "../../panels/provenance/provenanceCache";
import {
  answer,
  ask,
  askButton,
  asks,
  failure,
  field,
  http,
  setup,
} from "../test/AskPanelFixtures";
import { AskPanel } from "./AskPanel";

jest.mock("../../../services/httpClient", () =>
  require("../test/AskPanelMockFactories").httpClientMock(),
);
jest.mock("../../panels/provenance/provenanceTelemetry", () =>
  require("../test/AskPanelMockFactories").provenanceTelemetryMock(),
);
jest.mock("../../panels/insight/InsightMarkdown", () =>
  require("../test/AskPanelMockFactories").insightMarkdownMock(),
);

beforeEach(() => {
  jest.resetAllMocks();
  resetProvenanceCache();
  http.get.mockResolvedValue({ data: { items: [] } });
});

describe("AskPanel tier and error states (D5)", () => {
  it("a free-tier user sees the upsell instead of the field, and no ask request is ever sent", () => {
    setup("free");
    expect(screen.queryByRole("textbox")).not.toBeInTheDocument();
    expect(screen.getByText(/Asking about your data is on the beta plan\./)).toBeInTheDocument();
    const link = screen.getByRole("link", { name: /Request Beta access/ });
    expect(link).toHaveAttribute("href", "/settings#beta-access");
    expect(link).toHaveAttribute("target", "_blank");
    expect(link).toHaveTextContent("(opens in a new tab)");
    expect(http.post).not.toHaveBeenCalled();
  });

  it("a 403 TIER_FORBIDDEN shows the same upsell", async () => {
    http.post.mockRejectedValue(failure(403, { code: "TIER_FORBIDDEN", message: "x" }));
    setup();
    ask();
    expect(
      await screen.findByText(/Asking about your data is on the beta plan\./),
    ).toBeInTheDocument();
    expect(screen.queryByRole("textbox")).not.toBeInTheDocument();
  });

  it("a 429 shows the daily-chat-limit copy and never a digit of the limit", async () => {
    http.post.mockRejectedValue(
      failure(429, { code: "CHAT_LIMIT_REACHED", message: "limit 7351", limit: 7351 }),
    );
    const { container } = setup();
    ask();
    expect(
      await screen.findByText(
        "Daily chat limit reached. It resets at the start of the next UTC day.",
      ),
    ).toBeInTheDocument();
    for (const digit of "7351") expect(container).not.toHaveTextContent(digit);
    expect(screen.queryByRole("button", { name: "Retry" })).not.toBeInTheDocument();
  });

  it("truncated asks for a narrower question and keeps the question", async () => {
    http.post.mockRejectedValue(failure(422, { code: "ASK_ANSWER_TRUNCATED", message: "m" }));
    setup();
    ask("A very broad question");
    expect(
      await screen.findByText("That answer ran out of room. Try a narrower question."),
    ).toBeInTheDocument();
    expect(field()).toHaveValue("A very broad question");
  });

  // HEL-1775: the question belongs to the scope it was typed for, like the answer (useAsk reads another scope as idle).
  it("a scope change clears the typed question together with the answer, and the new scope's ask sends only what is typed there", async () => {
    http.post.mockResolvedValue({ data: answer({ pin: null }) });
    const { rerender } = setup();
    ask("Why is revenue up?");
    expect(await screen.findByText("Answer ready.")).toBeInTheDocument();
    expect(field()).toHaveValue("Why is revenue up?");

    rerender(<AskPanel scope={{ kind: "panel", id: "d-2", panelId: "pn-1" }} />);
    expect(field()).toHaveValue("");
    expect(screen.queryByText("Answer ready.")).not.toBeInTheDocument();
    expect(askButton()).toBeDisabled();
    expect(asks()).toHaveLength(1);
  });

  // HEL-2031 D6: a different PANEL of the same dashboard is a different scope.
  it("a different panel of the same dashboard clears the question and the answer", async () => {
    http.post.mockResolvedValue({ data: answer({ pin: null }) });
    const { rerender } = setup();
    ask("Why is revenue up?");
    expect(await screen.findByText("Answer ready.")).toBeInTheDocument();

    rerender(<AskPanel scope={{ kind: "panel", id: "d-1", panelId: "pn-2" }} />);
    expect(field()).toHaveValue("");
    expect(screen.queryByText("Answer ready.")).not.toBeInTheDocument();
  });

  it("the question survives a failed ask in the same scope", async () => {
    http.post.mockRejectedValue(failure(503, {}));
    setup();
    ask("Keep me");
    expect(await screen.findByText("Ask is unavailable right now.")).toBeInTheDocument();
    expect(field()).toHaveValue("Keep me");
  });

  it("ungrounded is neutral and never echoes server reasons", async () => {
    http.post.mockRejectedValue(
      failure(422, {
        code: "ASK_UNGROUNDED",
        message: "m",
        reasons: ["a number is not backed by a cited value"],
      }),
    );
    const { container } = setup();
    ask();
    expect(await screen.findByText("Couldn't ground an answer in this data.")).toBeInTheDocument();
    expect(container).not.toHaveTextContent("not backed");
    expect(field()).toHaveValue("Why is revenue up?");
  });

  it.each([
    ["503", () => failure(503, {})],
    ["network", () => new AxiosError("Network Error")],
  ])("%s shows the generic message and Retry re-sends the same question", async (_name, make) => {
    http.post.mockRejectedValueOnce(make());
    http.post.mockResolvedValueOnce({ data: answer({ pin: null }) });
    setup();
    ask("Same question");
    expect(await screen.findByText("Ask is unavailable right now.")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Retry" }));
    await screen.findByRole("region", { name: "Answer" });
    expect(asks().map(([, body]) => body)).toEqual([
      { question: "Same question" },
      { question: "Same question" },
    ]);
  });
});
