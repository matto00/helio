import { fireEvent, screen } from "@testing-library/react";
import { AxiosError, type AxiosResponse } from "axios";

import { httpClient } from "../../../services/httpClient";
import { renderWithStore } from "../../../test/renderWithStore";
import type { User } from "../../auth/types/user";
import type { AskScope } from "../types/ask";
import { AskPanel } from "../ui/AskPanel";

export const http = jest.mocked(httpClient);

export const user = (tier: User["tier"], id = "u-1"): User => ({
  id,
  email: "a@example.com",
  displayName: null,
  avatarUrl: null,
  createdAt: "2026-01-01T00:00:00Z",
  tier,
});

export const PIN_REQUEST = {
  kind: "insight",
  name: "Why is revenue up?",
  rootId: "p-1",
  config: { prompt: "Why is revenue up?", reads: { outputs: ["o-1", "o-2"] }, refresh: "manual" },
};

export function answer(over: Record<string, unknown> = {}) {
  return {
    answer: "Revenue is 10 [c1] and cost is 5 [c2]. Unknown [c9].",
    citations: [
      { id: "c1", outputId: "o-1", field: "revenue", number: 10, isPct: false },
      { id: "c2", outputId: "o-2", field: "cost", number: 5, isPct: false },
    ],
    citedOutputs: [
      { id: "o-1", name: "Revenue" },
      { id: "o-2", name: "Cost" },
    ],
    pin: { pipelineId: "p-1", request: PIN_REQUEST },
    ...over,
  };
}

export function failure(status: number, data: unknown): AxiosError {
  return new AxiosError("fail", undefined, undefined, undefined, { status, data } as AxiosResponse);
}

/** HEL-2031: the board kind is replaced by the panel kind; `id` stays the dashboard id. */
export const DASHBOARD: AskScope = { kind: "panel", id: "d-1", panelId: "pn-1" };
export const OUTPUT: AskScope = { kind: "output", id: "o-1" };

export function setup(
  tier: User["tier"] = "beta",
  props: { scope?: AskScope; draftActive?: boolean; ownerId?: string } = {},
) {
  const ctx = renderWithStore(
    <AskPanel scope={props.scope ?? DASHBOARD} draftActive={props.draftActive} />,
    {
      auth: { status: "authenticated", currentUser: user(tier) },
      dashboards: {
        items: [{ id: "d-1", name: "Board", ownerId: props.ownerId ?? "u-1" }],
        selectedDashboardId: "d-1",
      },
      pipelines: {
        items: [
          {
            id: "p-1",
            name: "Revenue rollup",
            roots: [],
            lastRunStatus: null,
            lastRunAt: null,
            lastRunRowCount: null,
          },
        ],
      },
    },
  );
  return ctx;
}

export const field = () => screen.getByRole("textbox", { name: "Your question" });
export const askButton = () => screen.getByRole("button", { name: "Ask" });

export function ask(text = "Why is revenue up?") {
  fireEvent.change(field(), { target: { value: text } });
  fireEvent.click(askButton());
}

export const asks = () => http.post.mock.calls.filter(([url]) => String(url).endsWith("/ask"));
