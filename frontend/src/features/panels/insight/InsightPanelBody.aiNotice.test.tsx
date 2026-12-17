// HEL-1875 -- the insight carries the short AI-generated label whenever model text is on screen, never in a state with none.
import { screen } from "@testing-library/react";

import { httpClient } from "../../../services/httpClient";
import { AI_GENERATED_LABEL } from "../../../shared/ui/AiNotice";
import { resetProvenanceCache } from "../provenance/provenanceCache";
import { resetInsightChrome } from "./insightChromeStore";
import { resetPipelineOwnership } from "./usePipelineOwnership";
import { OUTPUT, renderBody, renderResponse } from "../test/InsightPanelBodyHelpers";

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn() },
}));
jest.mock("../services/pipelineRunFanout", () => ({
  subscribeToPipelineTerminal: jest.fn(() => jest.fn()),
}));
jest.mock("../provenance/provenanceTelemetry", () => ({ onProvenanceOpened: jest.fn() }));
jest.mock("./InsightMarkdown", () => ({
  InsightMarkdown: ({ markdown }: { markdown: string }) => <p>{markdown}</p>,
}));

const http = jest.mocked(httpClient);

function mockApi(render: Record<string, unknown> | null, attemptStatus: string | null = null) {
  http.get.mockImplementation((url: string) => {
    if (url === "/api/outputs/o-1/insight") {
      return Promise.resolve({
        data: {
          outputId: "o-1",
          render,
          lastAttempt:
            attemptStatus === null
              ? null
              : {
                  id: "a-1",
                  status: attemptStatus,
                  trigger: "on_run",
                  createdAt: "2026-11-02T00:00:00Z",
                },
          canRefresh: false,
        },
      });
    }
    return Promise.reject(new Error(`unexpected GET ${url}`));
  });
}

beforeEach(() => {
  http.get.mockReset();
  resetProvenanceCache();
  resetInsightChrome();
  resetPipelineOwnership();
});

describe("InsightPanelBody AI disclosure", () => {
  it("labels a rendered insight once", async () => {
    mockApi(renderResponse({ markdown: "Revenue rose." }));
    renderBody("beta", OUTPUT, undefined, "u-owner");
    expect(await screen.findByText("Revenue rose.")).toBeInTheDocument();
    expect(screen.getAllByText(AI_GENERATED_LABEL)).toHaveLength(1);
  });

  it("labels the stale render shown after a failed update", async () => {
    mockApi(renderResponse({ markdown: "Revenue rose." }), "failed");
    renderBody("beta", OUTPUT, undefined, "u-owner");
    expect(await screen.findByText("Revenue rose.")).toBeInTheDocument();
    expect(screen.getAllByText(AI_GENERATED_LABEL)).toHaveLength(1);
  });

  it("labels the public viewer's render", async () => {
    http.get.mockImplementation((url: string) =>
      url === "/api/dashboards/d-1/panels/pan-1/insight"
        ? Promise.resolve({
            data: {
              render: {
                markdown: "Revenue rose.",
                renderedAt: "2026-11-01T10:00:00Z",
                citations: [],
              },
            },
          })
        : Promise.reject(new Error(`unexpected GET ${url}`)),
    );
    renderBody(
      "free",
      { kind: "insight", config: {}, schema: [], ownerId: null },
      { variant: "public", dashboardId: "d-1", token: "t" },
    );
    expect(await screen.findByText("Revenue rose.")).toBeInTheDocument();
    expect(screen.getAllByText(AI_GENERATED_LABEL)).toHaveLength(1);
  });

  it("shows no label in the not-yet-rendered state", async () => {
    mockApi(null);
    renderBody("beta", OUTPUT, undefined, "u-owner");
    expect(await screen.findByText(/Not yet rendered/i)).toBeInTheDocument();
    expect(screen.queryByText(AI_GENERATED_LABEL)).toBeNull();
  });
});
