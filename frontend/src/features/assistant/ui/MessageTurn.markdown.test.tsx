// HEL-2040 D2/D9/D10 -- the role branch and the plain-text fallback DOM. react-markdown is mocked in jest and the
// lazy view stays unresolved here, so only the Suspense fallback is rendered; the real rendering is asserted in e2e.
import { readFileSync } from "node:fs";
import { resolve } from "node:path";

import { act, render, screen } from "@testing-library/react";
import { AxiosError } from "axios";
import { Navigate, Route, Routes } from "react-router-dom";

import {
  converse as converseRequest,
  createConversation as createConversationRequest,
  getConversation as getConversationRequest,
  listConversations as listConversationsRequest,
} from "../services/assistantConversationsService";
import { renderWithStore } from "../../../test/renderWithStore";
import { ChatPage } from "./ChatPage";
import { MessageTurn } from "./MessageTurn";

jest.mock("../services/assistantConversationsService", () => ({
  listConversations: jest.fn(),
  getConversation: jest.fn(),
  updateConversation: jest.fn(),
  createConversation: jest.fn(),
  converse: jest.fn(),
}));

describe("MessageTurn markdown branch", () => {
  it("GUARD: a user turn stays one plain paragraph with its markdown syntax literal", () => {
    const { container } = render(<MessageTurn role="user" text="**not bold** # not a heading" />);
    const text = container.querySelector(".message-turn__text");
    expect(text?.tagName).toBe("P");
    expect(text).toHaveTextContent("**not bold** # not a heading");
    expect(container.querySelector("strong, h1, .message-turn__markdown")).toBeNull();
  });

  it("an assistant turn shows its raw text as the plain fallback while the view loads", () => {
    const { container } = render(<MessageTurn role="assistant" text={"**bold**\nsecond line"} />);
    const holder = container.querySelector(".message-turn__text");
    expect(holder?.tagName).toBe("DIV");
    const plain = container.querySelector(".message-turn__plain");
    expect(plain).not.toBeNull();
    expect(plain?.textContent).toBe("**bold**\nsecond line");
    expect(holder?.contains(plain)).toBe(true);
    expect(container.querySelector(".message-turn__markdown .message-turn__plain")).toBeNull();
  });
});

describe("static imports (HEL-512 entry-chunk guard)", () => {
  const dir = resolve(__dirname);
  const FORBIDDEN = [
    "react-markdown",
    "remark-gfm",
    "markdownUrls",
    "AssistantMarkdownView",
    "assistantMarkdownComponents",
  ];
  // Matches only static `import ... from "x"` / `export ... from "x"` declarations and bare `import "x"`; the dynamic
  // `import("./AssistantMarkdownView")` and a type-only import are not matched.
  const STATIC = /^\s*(?:import|export)\s+(?!type\b)(?:[^"'()]*?\s+from\s+)?["']([^"']+)["']/gm;

  function staticSpecifiers(file: string): string[] {
    const source = readFileSync(resolve(dir, file), "utf8");
    return Array.from(source.matchAll(STATIC), (m) => m[1]);
  }

  it.each(["MessageTurn.tsx", "AssistantMarkdown.tsx"])(
    "%s imports no renderer statically",
    (file) => {
      const specifiers = staticSpecifiers(file);
      for (const bad of FORBIDDEN) {
        expect(specifiers.filter((s) => s.includes(bad))).toEqual([]);
      }
    },
  );
});

describe("a reply recovered by converse polling (HEL-2038)", () => {
  const converseMock = jest.mocked(converseRequest);
  const createMock = jest.mocked(createConversationRequest);
  const getMock = jest.mocked(getConversationRequest);
  const listMock = jest.mocked(listConversationsRequest);

  const withReply = (key: string | undefined) =>
    ({
      id: "new-1",
      title: "Why did revenue dip",
      pinned: false,
      updatedAt: "2026-12-14T00:00:01Z",
      transcript: [
        { role: "assistant", content: [{ blockType: "text", text: "Revenue **dipped** in May." }] },
      ],
      lastIdempotencyKey: key,
    }) as never;

  beforeEach(() => {
    jest.resetAllMocks();
    jest.useFakeTimers();
    listMock.mockResolvedValue([]);
    createMock.mockResolvedValue({
      id: "new-1",
      title: "Why did revenue dip",
      pinned: false,
      updatedAt: "2026-12-14T00:00:00Z",
      transcript: [],
    } as never);
  });

  afterEach(() => {
    jest.useRealTimers();
  });

  it("takes the assistant branch, not the user paragraph", async () => {
    converseMock.mockRejectedValueOnce(new AxiosError("Network Error", "ERR_NETWORK"));
    getMock
      .mockResolvedValueOnce(withReply("older"))
      .mockResolvedValueOnce(withReply("older"))
      .mockImplementation(async () => withReply(String(converseMock.mock.calls[0][2])));

    const { container } = renderWithStore(
      <Routes>
        <Route
          path="/"
          element={
            <Navigate to="/chat" replace state={{ draft: "why did revenue dip", autoSend: true }} />
          }
        />
        <Route path="/chat" element={<ChatPage />} />
      </Routes>,
      {
        auth: {
          status: "authenticated",
          currentUser: {
            id: "u1",
            email: "a@b.c",
            displayName: null,
            avatarUrl: null,
            createdAt: "2026-01-01T00:00:00Z",
            tier: "beta",
          },
        },
      },
    );
    await act(async () => {
      await jest.advanceTimersByTimeAsync(10_000);
    });

    const turn = container.querySelector(".message-turn--assistant .message-turn__text");
    expect(turn).not.toBeNull();
    expect(turn?.tagName).toBe("DIV");
    expect(turn).toHaveTextContent("Revenue **dipped** in May.");
    expect(screen.queryByText("The assistant is still working…")).not.toBeInTheDocument();
  });
});
