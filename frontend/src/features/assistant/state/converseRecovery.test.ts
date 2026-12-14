import { readFileSync } from "node:fs";
import { resolve } from "node:path";

import Ajv2020 from "ajv/dist/2020";
import { AxiosError, type AxiosResponse } from "axios";

import { getConversation } from "../services/assistantConversationsService";
import type { AssistantConversationDetail } from "../types";
import { bumpSessionEpoch } from "../../../shared/session/sessionEpoch";
import { awaitSavedTurn, isCutOff } from "./converseRecovery";

jest.mock("../services/assistantConversationsService", () => ({
  getConversation: jest.fn(),
}));

const getConversationMock = jest.mocked(getConversation);

// HEL-2038 C11: the 503 body is ONE wire contract. The backend spec asserts the real route writes exactly this fixture;
// here the same file is validated against the committed schema and fed to the client's cut-off detection.
const root = resolve(__dirname, "../../../../..");
const readJson = (p: string): unknown => JSON.parse(readFileSync(resolve(root, p), "utf8"));
const timeoutBody = readJson("shared-test-fixtures/converse-timeout/response.json");
const timeoutSchema = new Ajv2020({ allErrors: true, validateFormats: false }).compile(
  readJson("schemas/assistant/converse-timeout-response.schema.json") as object,
);

function httpError(status: number, data: unknown): AxiosError {
  return new AxiosError("failed", undefined, undefined, undefined, {
    status,
    data,
    statusText: "",
    headers: {},
    config: {} as AxiosResponse["config"],
  } as AxiosResponse);
}

function networkError(): AxiosError {
  return new AxiosError("Network Error", "ERR_NETWORK");
}

function detailWithKey(key: string | undefined): AssistantConversationDetail {
  return {
    id: "conv-1",
    title: "Chat",
    pinned: false,
    updatedAt: "2026-12-14T00:00:00Z",
    transcript: [],
    lastIdempotencyKey: key,
  };
}

/** A fake clock: `sleep` advances `now`, so a poll loop runs in no real time. */
function fakeClock() {
  let t = 0;
  const sleeps: number[] = [];
  return {
    now: () => t,
    sleep: async (ms: number) => {
      sleeps.push(ms);
      t += ms;
    },
    sleeps,
  };
}

describe("isCutOff", () => {
  it("the shared fixture is a valid timeout body", () => {
    expect(timeoutSchema(timeoutBody)).toBe(true);
  });

  it("is true for a request that got no response at all (the browser's bare Network Error)", () => {
    expect(isCutOff(networkError())).toBe(true);
  });

  it("is true for a 504 from the platform", () => {
    expect(isCutOff(httpError(504, "upstream timed out"))).toBe(true);
  });

  it("is true for the 503 whose body is the shared CONVERSE_TIMEOUT fixture", () => {
    expect(isCutOff(httpError(503, timeoutBody))).toBe(true);
  });

  it("is false for a 503 with any other body (assistant not configured)", () => {
    expect(isCutOff(httpError(503, { error: "Assistant conversation is not configured" }))).toBe(
      false,
    );
  });

  it("is false for a real failure and for a non-axios error", () => {
    expect(isCutOff(httpError(502, { error: "Claude API error" }))).toBe(false);
    expect(isCutOff(httpError(429, { code: "CHAT_LIMIT_REACHED", message: "x" }))).toBe(false);
    expect(isCutOff(new Error("Network Error"))).toBe(false);
  });
});

describe("awaitSavedTurn", () => {
  beforeEach(() => {
    getConversationMock.mockReset();
  });

  it("resolves with the detail as soon as the poll sees the key (third poll)", async () => {
    const clock = fakeClock();
    getConversationMock
      .mockResolvedValueOnce(detailWithKey("old"))
      .mockResolvedValueOnce(detailWithKey(undefined))
      .mockResolvedValueOnce(detailWithKey("key-1"));

    const result = await awaitSavedTurn("conv-1", "key-1", clock);

    expect(result).toEqual({ kind: "saved", detail: detailWithKey("key-1") });
    expect(getConversationMock).toHaveBeenCalledTimes(3);
    expect(clock.sleeps).toEqual([3000, 3000, 3000]);
  });

  it("gives up with expired when the 300 s window ends without the key", async () => {
    const clock = fakeClock();
    getConversationMock.mockResolvedValue(detailWithKey("old"));

    const result = await awaitSavedTurn("conv-1", "key-1", clock);

    expect(result).toEqual({ kind: "expired" });
    expect(clock.now()).toBeGreaterThanOrEqual(300_000);
    expect(clock.now()).toBeLessThanOrEqual(303_000);
    expect(getConversationMock.mock.calls.length).toBeGreaterThanOrEqual(99);
  });

  it("abandons silently when the session changes mid-poll", async () => {
    const clock = fakeClock();
    getConversationMock.mockImplementation(async () => {
      bumpSessionEpoch();
      return detailWithKey("old");
    });

    const result = await awaitSavedTurn("conv-1", "key-1", clock);

    expect(result).toEqual({ kind: "session-changed" });
    expect(getConversationMock).toHaveBeenCalledTimes(1);
  });

  it.each([401, 403, 404])("stops at once on a %i poll status", async (status) => {
    const clock = fakeClock();
    getConversationMock.mockRejectedValue(httpError(status, { error: "no" }));

    const result = await awaitSavedTurn("conv-1", "key-1", clock);

    expect(result).toEqual({ kind: "unreachable" });
    expect(getConversationMock).toHaveBeenCalledTimes(1);
  });

  it("retries a network-level poll failure and still finds the saved turn", async () => {
    const clock = fakeClock();
    getConversationMock
      .mockRejectedValueOnce(networkError())
      .mockRejectedValueOnce(networkError())
      .mockResolvedValueOnce(detailWithKey("key-1"));

    const result = await awaitSavedTurn("conv-1", "key-1", clock);

    expect(result).toEqual({ kind: "saved", detail: detailWithKey("key-1") });
  });

  it("stops as unreachable after five consecutive network-level poll failures", async () => {
    const clock = fakeClock();
    getConversationMock.mockRejectedValue(networkError());

    const result = await awaitSavedTurn("conv-1", "key-1", clock);

    expect(result).toEqual({ kind: "unreachable" });
    expect(getConversationMock).toHaveBeenCalledTimes(5);
  });

  it("a success between failures resets the consecutive-failure count", async () => {
    const clock = fakeClock();
    for (let i = 0; i < 4; i += 1) getConversationMock.mockRejectedValueOnce(networkError());
    getConversationMock.mockResolvedValueOnce(detailWithKey("old"));
    for (let i = 0; i < 4; i += 1) getConversationMock.mockRejectedValueOnce(networkError());
    getConversationMock.mockResolvedValueOnce(detailWithKey("key-1"));

    const result = await awaitSavedTurn("conv-1", "key-1", clock);

    expect(result).toEqual({ kind: "saved", detail: detailWithKey("key-1") });
  });
});
