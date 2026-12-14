// HEL-2041 -- a route-stubbed transcript (no model call) holding one of every kind of tool step, with fixture ids that
// must never show in the default view, and a reply that mentions a known id.

export const DASH_ID = "3f2b8c1e-9d4a-4e7b-8a21-5c6d7e8f9a0b";
export const DASH_NAME = "Sales overview";
export const SQL_HOST = "db.internal.example";
export const SQL_PASSWORD = "hunter2-fixture";
export const LINK_URL = `https://example.com/dashboards/${DASH_ID}`;

type Block =
  | { blockType: "text"; text: string }
  | { blockType: "tool_use"; id: string; name: string; input: unknown }
  | { blockType: "server_tool_use"; id: string; name: string; input: unknown }
  | { blockType: "tool_result"; toolUseId: string; content: string; isError: boolean }
  | { blockType: "web_search_tool_result"; toolUseId: string; name: string; result: unknown };

export interface StepTurn {
  role: "user" | "assistant";
  content: Block[];
}

export function stepTranscript(): StepTurn[] {
  return [
    { role: "user", content: [{ blockType: "text", text: "Find my sales board" }] },
    {
      role: "assistant",
      content: [
        { blockType: "tool_use", id: "t-find", name: "find", input: { query: "sales" } },
        {
          blockType: "server_tool_use",
          id: "t-web",
          name: "web_search",
          input: { query: "quarterly sales" },
        },
        {
          blockType: "tool_use",
          id: "t-get",
          name: "get_resource",
          input: { id: DASH_ID, type: "dashboard" },
        },
        {
          blockType: "tool_use",
          id: "t-sql",
          name: "test_connection",
          input: { type: "sql", config: { host: SQL_HOST, user: "admin", password: SQL_PASSWORD } },
        },
      ],
    },
    {
      role: "user",
      content: [
        {
          blockType: "tool_result",
          toolUseId: "t-find",
          content: JSON.stringify([
            { id: DASH_ID, resourceType: "dashboard", name: DASH_NAME, description: "" },
          ]),
          isError: false,
        },
        {
          blockType: "web_search_tool_result",
          toolUseId: "t-web",
          name: "web_search",
          result: [{ url: "https://example.com" }],
        },
        {
          blockType: "tool_result",
          toolUseId: "t-get",
          content: JSON.stringify({ resourceType: "dashboard", name: DASH_NAME, panels: [] }),
          isError: false,
        },
        {
          blockType: "tool_result",
          toolUseId: "t-sql",
          content: JSON.stringify({ ok: true }),
          isError: false,
        },
      ],
    },
    {
      role: "assistant",
      content: [
        { blockType: "text", text: `Found it: ${DASH_ID}. Open [the board](${LINK_URL}).` },
      ],
    },
  ];
}
