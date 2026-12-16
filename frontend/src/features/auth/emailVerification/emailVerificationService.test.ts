// HEL-1715 seam: the web half of the verification wire. The bodies the real backend routes write are committed under
// `shared-test-fixtures/email-verification` (`EmailVerificationSeamSpec` asserts the server writes exactly these); here the
// real service maps each one to its outcome, so a wording or code change on either side fails one of the two suites.

import { AxiosError, type AxiosResponse } from "axios";

import { httpClient } from "../../../services/httpClient";
import { confirmEmailVerification, sendVerificationLink } from "./emailVerificationService";
import confirmExpired from "../../../../../shared-test-fixtures/email-verification/confirm-expired.json";
import confirmInvalid from "../../../../../shared-test-fixtures/email-verification/confirm-invalid.json";
import confirmUsed from "../../../../../shared-test-fixtures/email-verification/confirm-used.json";
import sendAlreadyVerified from "../../../../../shared-test-fixtures/email-verification/send-already-verified.json";
import sendRateLimited from "../../../../../shared-test-fixtures/email-verification/send-rate-limited.json";
import sendRejected from "../../../../../shared-test-fixtures/email-verification/send-rejected.json";
import sendUnavailable from "../../../../../shared-test-fixtures/email-verification/send-unavailable.json";
import sendUnknown from "../../../../../shared-test-fixtures/email-verification/send-unknown.json";

interface Fixture {
  status: number;
  retryAfterSeconds?: number;
  body: { message: string; code: string };
}

function refuse(fixture: Fixture): AxiosError {
  const headers =
    fixture.retryAfterSeconds === undefined
      ? {}
      : { "retry-after": String(fixture.retryAfterSeconds) };
  return new AxiosError("refused", String(fixture.status), undefined, undefined, {
    status: fixture.status,
    data: fixture.body,
    headers,
  } as unknown as AxiosResponse);
}

describe("sendVerificationLink", () => {
  afterEach(() => jest.restoreAllMocks());

  it("is accepted on a 204", async () => {
    jest.spyOn(httpClient, "post").mockResolvedValue({ status: 204 });
    expect(await sendVerificationLink()).toEqual({ kind: "accepted" });
    expect(httpClient.post).toHaveBeenCalledWith("/api/auth/email-verification/send");
  });

  it.each([
    ["alreadyVerified", sendAlreadyVerified],
    ["unavailable", sendUnavailable],
    ["rejected", sendRejected],
    ["unknown", sendUnknown],
  ] as const)("maps the %s fixture and keeps the server's own message", async (kind, fixture) => {
    jest.spyOn(httpClient, "post").mockRejectedValue(refuse(fixture));
    expect(await sendVerificationLink()).toEqual({ kind, message: fixture.body.message });
  });

  it("reads the wait from Retry-After on a rate limit", async () => {
    jest.spyOn(httpClient, "post").mockRejectedValue(refuse(sendRateLimited));
    expect(await sendVerificationLink()).toEqual({
      kind: "rateLimited",
      message: sendRateLimited.body.message,
      retryAfterSeconds: 45,
    });
  });

  it("treats an unreachable server as a generic failure, never as a delivery", async () => {
    jest.spyOn(httpClient, "post").mockRejectedValue(new Error("offline"));
    const outcome = await sendVerificationLink();
    expect(outcome.kind).toBe("failed");
  });
});

describe("confirmEmailVerification", () => {
  afterEach(() => jest.restoreAllMocks());

  it("posts only the token and reports verified", async () => {
    jest.spyOn(httpClient, "post").mockResolvedValue({ status: 200, data: { status: "verified" } });
    expect(await confirmEmailVerification("tok")).toEqual({ kind: "verified" });
    expect(httpClient.post).toHaveBeenCalledWith("/api/auth/email-verification/confirm", {
      token: "tok",
    });
  });

  it.each([
    ["expired", confirmExpired],
    ["used", confirmUsed],
    ["invalid", confirmInvalid],
  ] as const)("maps the %s fixture", async (kind, fixture) => {
    jest.spyOn(httpClient, "post").mockRejectedValue(refuse(fixture));
    expect(await confirmEmailVerification("tok")).toEqual({
      kind,
      message: fixture.body.message,
    });
  });

  it("reports a network failure as retryable, not as a refused link", async () => {
    jest.spyOn(httpClient, "post").mockRejectedValue(new Error("offline"));
    expect((await confirmEmailVerification("tok")).kind).toBe("failed");
  });

  // HEL-837: the confirm route is counted against the per-address anonymous budget, so it can answer 429 with the wait.
  it("shows the server's message on a 429, not the connection fallback", async () => {
    const message = "Too many requests. Try again in 40 seconds.";
    jest
      .spyOn(httpClient, "post")
      .mockRejectedValue(refuse({ status: 429, body: { message, code: "RATE_LIMITED" } }));
    expect(await confirmEmailVerification("tok")).toEqual({ kind: "failed", message });
  });

  it("keeps the connection fallback for a 429 without a message", async () => {
    jest
      .spyOn(httpClient, "post")
      .mockRejectedValue(refuse({ status: 429, body: { message: "", code: "" } }));
    expect(await confirmEmailVerification("tok")).toEqual({
      kind: "failed",
      message: "Could not reach the server. Check your connection and try again.",
    });
  });
});
