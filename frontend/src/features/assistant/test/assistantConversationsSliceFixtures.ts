import type { AssistantConversationDetail, AssistantConversationSummary } from "../types";

export const summary: AssistantConversationSummary = {
  id: "conv-1",
  title: "Netflix dashboard build",
  pinned: false,
  updatedAt: "2026-08-01T00:00:00Z",
};

export const detail: AssistantConversationDetail = {
  ...summary,
  transcript: [{ role: "user", content: [{ blockType: "text", text: "Hello" }] }],
};
