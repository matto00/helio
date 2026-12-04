import type { AssistantConversationDetail, AssistantConversationSummary } from "../types";

export const summaryOne: AssistantConversationSummary = {
  id: "conv-1",
  title: "Netflix dashboard build",
  pinned: false,
  updatedAt: "2026-08-01T00:00:00Z",
};

export const summaryTwo: AssistantConversationSummary = {
  id: "conv-2",
  title: "Revenue pipeline debug",
  pinned: false,
  updatedAt: "2026-08-02T00:00:00Z",
};

export function detailOf(
  summary: AssistantConversationSummary,
  messageCount: number,
): AssistantConversationDetail {
  return {
    ...summary,
    transcript: Array.from({ length: messageCount }, () => ({
      role: "user",
      content: [{ blockType: "text" as const, text: "hi" }],
    })),
  };
}
