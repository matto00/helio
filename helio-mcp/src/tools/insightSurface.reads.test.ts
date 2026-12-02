/**
 * `get_output_insight`, `refresh_insight` and `ask_dashboard` surfaces (HEL-1747).
 *
 * Split from `insightSurface.test.ts` (HEL-1945); the describe titles and test names are unchanged.
 */

import { connectMcp, resultText } from "../testing/mcpFetchHarness.js";
import { recorder, listTools } from "../testing/insightSurfaceHarness.js";

describe("get_output_insight", () => {
  const body = {
    outputId: "o-1",
    render: { id: "r1", markdown: "Up [c1].", citations: [{ id: "c1" }], trigger: "manual" },
    lastAttempt: { id: "r1", status: "ok", trigger: "manual", createdAt: "x" },
    canRefresh: true,
  };

  it("issues one GET and returns the body unchanged", async () => {
    const { fake, calls } = recorder({
      "GET /api/outputs/o-1/insight": { status: 200, body },
    });
    const h = await connectMcp(fake);
    try {
      const result = await h.client.callTool({
        name: "get_output_insight",
        arguments: { outputId: "o-1" },
      });

      expect(calls).toEqual([{ method: "GET", path: "/api/outputs/o-1/insight", body: undefined }]);
      expect(JSON.parse(resultText(result))).toEqual(body);
    } finally {
      await h.close();
    }
  });

  it("surfaces a 404 as a tool error and issues no other request", async () => {
    const { fake, calls } = recorder({
      "GET /api/outputs/o-1/insight": { status: 404, body: { message: "Output not found" } },
    });
    const h = await connectMcp(fake);
    try {
      const result = await h.client.callTool({
        name: "get_output_insight",
        arguments: { outputId: "o-1" },
      });

      expect((result as { isError?: boolean }).isError).toBe(true);
      expect(resultText(result)).toContain("404");
      expect(calls).toHaveLength(1);
    } finally {
      await h.close();
    }
  });

  it("describes the role-shaped read and that it never renders", async () => {
    const h = await connectMcp(() => ({ status: 500, body: {} }));
    try {
      const text = (await listTools(h)).find((t) => t.name === "get_output_insight")?.description;

      expect(text).toContain("role-shaped");
      expect(text).toContain("canRefresh");
      expect(text).toContain("never renders");
      expect(text).toContain("not_updated");
    } finally {
      await h.close();
    }
  });
});

describe("refresh_insight", () => {
  it("issues one POST with no body and returns {outputId, started}", async () => {
    const { fake, calls } = recorder({
      "POST /api/outputs/o-1/insight/refresh": {
        status: 202,
        body: { outputId: "o-1", started: true },
      },
    });
    const h = await connectMcp(fake);
    try {
      const result = await h.client.callTool({
        name: "refresh_insight",
        arguments: { outputId: "o-1" },
      });

      expect(calls).toEqual([
        { method: "POST", path: "/api/outputs/o-1/insight/refresh", body: undefined },
      ]);
      expect(JSON.parse(resultText(result))).toEqual({ outputId: "o-1", started: true });
    } finally {
      await h.close();
    }
  });

  it("exposes no trigger argument and documents the asynchronous contract", async () => {
    const h = await connectMcp(() => ({ status: 500, body: {} }));
    try {
      const tool = (await listTools(h)).find((t) => t.name === "refresh_insight");

      expect(Object.keys((tool?.inputSchema as { properties: object }).properties)).toEqual([
        "outputId",
      ]);
      expect(tool?.description).toContain("asynchronous");
      expect(tool?.description).toContain("started: false");
      expect(tool?.description).toContain("429");
      expect(tool?.description).toContain("403");
    } finally {
      await h.close();
    }
  });
});

describe("ask_dashboard", () => {
  const answer = {
    answer: "Revenue is 10 [c1].",
    citations: [{ id: "c1", outputId: "o-1", field: "amount", number: 10, isPct: false }],
    citedOutputs: [{ id: "o-1", name: "Revenue" }],
    pin: null,
  };

  it("issues one POST whose body is exactly {question} and returns the answer", async () => {
    const { fake, calls } = recorder({
      "POST /api/dashboards/d-1/ask": { status: 200, body: answer },
    });
    const h = await connectMcp(fake);
    try {
      const result = await h.client.callTool({
        name: "ask_dashboard",
        arguments: { dashboardId: "d-1", question: "How is revenue?" },
      });

      expect(calls).toEqual([
        { method: "POST", path: "/api/dashboards/d-1/ask", body: { question: "How is revenue?" } },
      ]);
      expect(JSON.parse(resultText(result))).toEqual(answer);
    } finally {
      await h.close();
    }
  });

  it.each([
    ["empty", ""],
    ["2001 characters", "x".repeat(2001)],
  ])("rejects a %s question before any request", async (_label, question) => {
    const { fake, calls } = recorder({});
    const h = await connectMcp(fake);
    try {
      const result = await h.client.callTool({
        name: "ask_dashboard",
        arguments: { dashboardId: "d-1", question },
      });

      expect((result as { isError?: boolean }).isError).toBe(true);
      expect(calls).toEqual([]);
    } finally {
      await h.close();
    }
  });

  it("takes no model argument and documents pin and the error bodies", async () => {
    const h = await connectMcp(() => ({ status: 500, body: {} }));
    try {
      const tool = (await listTools(h)).find((t) => t.name === "ask_dashboard");
      const props = Object.keys((tool?.inputSchema as { properties: object }).properties).sort();

      expect(props).toEqual(["dashboardId", "question"]);
      for (const needle of [
        "ASK_UNGROUNDED",
        "ASK_ANSWER_TRUNCATED",
        "TIER_FORBIDDEN",
        "CHAT_LIMIT_REACHED",
        "503",
        "404",
        "pin.request",
        "add_output",
        "nothing is persisted",
      ]) {
        expect(tool?.description).toContain(needle);
      }
    } finally {
      await h.close();
    }
  });

  it("surfaces a 422 ASK_UNGROUNDED as a tool error", async () => {
    const { fake } = recorder({
      "POST /api/dashboards/d-1/ask": {
        status: 422,
        body: { code: "ASK_UNGROUNDED", message: "not grounded", reasons: ["a"] },
      },
    });
    const h = await connectMcp(fake);
    try {
      const result = await h.client.callTool({
        name: "ask_dashboard",
        arguments: { dashboardId: "d-1", question: "q" },
      });

      expect((result as { isError?: boolean }).isError).toBe(true);
      expect(resultText(result)).toContain("422");
    } finally {
      await h.close();
    }
  });
});
