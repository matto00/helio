import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { httpClient } from "../../../services/httpClient";
import { resetProvenanceCache } from "../provenance/provenanceCache";
import { resetInsightChrome } from "./insightChromeStore";
import { resetPipelineOwnership } from "./usePipelineOwnership";
import { renderResponse, renderBody } from "../test/InsightPanelBodyHelpers";

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn() },
}));

jest.mock("../services/pipelineRunFanout", () => ({
  subscribeToPipelineTerminal: jest.fn(() => jest.fn()),
}));

jest.mock("../provenance/provenanceTelemetry", () => ({ onProvenanceOpened: jest.fn() }));

// react-markdown is mocked in jest; the real renderer is asserted in e2e. This stub renders text and the chips for known markers.
jest.mock("./InsightMarkdown", () => ({
  InsightMarkdown: ({
    markdown,
    citations,
    renderCitation,
  }: {
    markdown: string;
    citations: string[];
    renderCitation: (id: string) => import("react").ReactNode;
  }) => (
    <p>
      {markdown.split(/(\[c\d+\])/).map((part, i) => {
        const id = /^\[(c\d+)\]$/.exec(part)?.[1];
        return id && citations.includes(id) ? <span key={i}>{renderCitation(id)}</span> : part;
      })}
    </p>
  ),
}));

const http = jest.mocked(httpClient);

function mockApi(opts: {
  render?: Record<string, unknown> | null;
  attempt?: string | null;
  pipelineOwner?: string;
  canRefresh?: boolean;
  attemptId?: () => string;
}) {
  http.get.mockImplementation((url: string) => {
    if (url === "/api/outputs/o-1/insight") {
      return Promise.resolve({
        data: {
          outputId: "o-1",
          render: opts.render === undefined ? renderResponse() : opts.render,
          lastAttempt:
            opts.attempt == null
              ? null
              : {
                  id: opts.attemptId ? opts.attemptId() : "a-1",
                  status: opts.attempt,
                  trigger: "on_run",
                  createdAt: "2026-11-02T00:00:00Z",
                },
          canRefresh: opts.canRefresh ?? false,
        },
      });
    }
    if (url === "/api/pipelines/p-1") {
      return Promise.resolve({ data: { id: "p-1", ownerId: opts.pipelineOwner ?? "u-owner" } });
    }
    return Promise.reject(new Error(`unexpected GET ${url}`));
  });
}

beforeEach(() => {
  jest.clearAllMocks();
  resetProvenanceCache();
  resetInsightChrome();
  resetPipelineOwnership();
});

describe("InsightPanelBody", () => {
  describe("Refresh (HEL-1743)", () => {
    afterEach(() => jest.useRealTimers());

    it("is shown only when the read says canRefresh, and never on a public panel", async () => {
      mockApi({ attempt: "ok", canRefresh: false });
      const { unmount } = renderBody();
      await screen.findByText(/Revenue rose/);
      expect(screen.queryByRole("button", { name: "Update insight" })).toBeNull();
      unmount();
      mockApi({ attempt: "ok", canRefresh: true });
      renderBody();
      expect(await screen.findByRole("button", { name: "Update insight" })).toBeEnabled();
    });

    it("is offered in the not-yet-rendered state too", async () => {
      mockApi({ render: null, attempt: null, canRefresh: true });
      renderBody();
      expect(await screen.findByRole("button", { name: "Update insight" })).toBeInTheDocument();
    });

    it("posts the refresh, shows the rendering state, polls until the newest attempt changes, then clears", async () => {
      jest.useFakeTimers();
      let n = 0;
      mockApi({ attempt: "ok", canRefresh: true, attemptId: () => (n >= 3 ? "a-2" : "a-1") });
      http.post.mockResolvedValue({ data: { outputId: "o-1", started: true } });
      renderBody();
      const button = await screen.findByRole("button", { name: "Update insight" });
      n = 0;
      fireEvent.click(button);
      await waitFor(() =>
        expect(http.post).toHaveBeenCalledWith("/api/outputs/o-1/insight/refresh", undefined),
      );
      expect(await screen.findByText("Updating…")).toBeInTheDocument();
      expect(screen.getByRole("button", { name: "Updating…" })).toBeDisabled();
      n = 3; // the server now answers with a newer attempt
      await act(async () => {
        await jest.advanceTimersByTimeAsync(2100);
      });
      await waitFor(() => expect(screen.queryByText("Updating…")).toBeNull());
      expect(screen.getByRole("button", { name: "Update insight" })).toBeEnabled();
    });

    it("stops polling after 45 seconds when nothing changes", async () => {
      jest.useFakeTimers();
      mockApi({ attempt: "ok", canRefresh: true });
      http.post.mockResolvedValue({ data: { outputId: "o-1", started: false } });
      renderBody();
      fireEvent.click(await screen.findByRole("button", { name: "Update insight" }));
      expect(await screen.findByText("Updating…")).toBeInTheDocument();
      await act(async () => {
        await jest.advanceTimersByTimeAsync(46000);
      });
      await waitFor(() => expect(screen.queryByText("Updating…")).toBeNull());
    });

    it("clears the pending state and says so inline when the post fails (429), never silently", async () => {
      mockApi({ attempt: "ok", canRefresh: true });
      http.post.mockRejectedValue(new Error("429"));
      renderBody();
      fireEvent.click(await screen.findByRole("button", { name: "Update insight" }));
      expect(await screen.findByRole("alert")).toHaveTextContent(
        "Couldn't start an update. Try again shortly.",
      );
      expect(screen.getByRole("button", { name: "Update insight" })).toBeEnabled();
      expect(screen.queryByText("Updating…")).toBeNull();
    });

    it("renders the status note directly under the text, before the action (a short panel scrolls the action, not the note)", async () => {
      mockApi({ attempt: "skipped_quota", canRefresh: true });
      renderBody();
      const note = await screen.findByText(/daily AI limit was reached/i);
      const action = screen.getByRole("button", { name: "Update insight" });
      expect(note.compareDocumentPosition(action) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    });

    it("names the action for what it does, not Refresh (the card header's icon is the free re-read)", async () => {
      mockApi({ attempt: "ok", canRefresh: true });
      renderBody();
      await screen.findByRole("button", { name: "Update insight" });
      expect(screen.queryByRole("button", { name: /^Refresh/ })).toBeNull();
    });

    it.each([
      ["not yet rendered", { render: null, attempt: null }],
      ["failed with no render", { render: null, attempt: "failed" }],
    ])(
      "puts the status and the action in ONE centred column container (%s), not sibling fragments",
      async (_name, opts) => {
        mockApi({ ...opts, canRefresh: true });
        renderBody();
        const action = await screen.findByRole("button", { name: "Update insight" });
        const status = screen.getByRole("status");
        const column = action.parentElement as HTMLElement;
        expect(status.parentElement).toBe(column);
        expect(column).toHaveClass("panel-content", "panel-content--state");
        expect(column).not.toHaveAttribute("role");
        expect(status.contains(action)).toBe(false);
      },
    );

    it("says Updating… once, not twice, when refreshing with no render", async () => {
      jest.useFakeTimers();
      mockApi({ render: null, attempt: null, canRefresh: true });
      http.post.mockResolvedValue({ data: { outputId: "o-1", started: true } });
      renderBody();
      fireEvent.click(await screen.findByRole("button", { name: "Update insight" }));
      await screen.findAllByText("Updating…");
      expect(screen.getAllByText("Updating…")).toHaveLength(1);
    });

    it("keeps the action out of the live status region in the failed, no-render state", async () => {
      mockApi({ render: null, attempt: "failed", canRefresh: true });
      renderBody();
      const action = await screen.findByRole("button", { name: "Update insight" });
      expect(action.closest('[role="status"]')).toBeNull();
      expect(screen.getByText("The last update failed")).toBeInTheDocument();
    });

    it("shows the pending state on the button itself, adding no extra line that could push it out of the panel", async () => {
      jest.useFakeTimers();
      mockApi({ attempt: "ok", canRefresh: true });
      http.post.mockResolvedValue({ data: { outputId: "o-1", started: true } });
      const { container } = renderBody();
      fireEvent.click(await screen.findByRole("button", { name: "Update insight" }));
      const busy = await screen.findByRole("button", { name: "Updating…" });
      expect(busy).toHaveAttribute("aria-busy", "true");
      expect(container.querySelectorAll(".insight-panel__note")).toHaveLength(0);
    });
  });
});
