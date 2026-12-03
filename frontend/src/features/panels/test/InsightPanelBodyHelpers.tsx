// HEL-1744 D4/D7 -- the insight panel body through the real service mapping (httpClient mocked): states, footer time,
// refresh re-fetch, and never a cost/model/token value.
import { configureStore } from "@reduxjs/toolkit";
import { render } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter } from "react-router-dom";
import { authReducer } from "../../auth/state/authSlice";
import type { UserTier } from "../../auth/types/user";
import { InsightPanelBody } from "../insight/InsightPanelBody";
import type { Output, PublicOutputMeta } from "../../pipelines/types/output";

export const OUTPUT: Output = {
  id: "o-1",
  pipelineId: "p-1",
  nodeStepId: "s-1",
  ownerId: "u-editor",
  name: "Insight",
  kind: "insight",
  config: {},
  schema: [],
  createdAt: "",
  updatedAt: "",
};

export const SECRETS = { model: "model-secret-xyz", inputTokens: 987654, costMicros: 4242421 };

export function renderResponse(over: Record<string, unknown> = {}) {
  return {
    id: "r-1",
    markdown: "Revenue rose [c1]. Churn fell [c2].",
    citations: [
      { id: "c1", outputId: "t-1", field: "revenue", number: 12.5, isPct: false },
      { id: "c2", outputId: "t-2", field: "churn", number: 3, isPct: true },
    ],
    trigger: "on_run",
    createdAt: "2026-11-01T10:00:00Z",
    ...SECRETS,
    ...over,
  };
}

export function renderBody(
  tier: UserTier = "beta",
  output: Output | PublicOutputMeta = OUTPUT,
  historySource?: { variant: "public"; dashboardId: string; token: string },
  currentUserId = "u-owner",
) {
  const initial = authReducer(undefined, { type: "init" });
  const store = configureStore({
    reducer: { auth: authReducer },
    preloadedState: {
      auth: {
        ...initial,
        currentUser: {
          id: currentUserId,
          email: "u@test.local",
          displayName: null,
          avatarUrl: null,
          createdAt: "2026-01-01T00:00:00Z",
          tier,
        },
      },
    },
  });
  return render(
    <MemoryRouter>
      <Provider store={store}>
        <InsightPanelBody
          panelId="pan-1"
          outputId="o-1"
          output={output}
          historySource={historySource}
        />
      </Provider>
    </MemoryRouter>,
  );
}
